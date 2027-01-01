package com.dhj.actinium.render.terrain.deferred;

import com.dhj.actinium.render.terrain.deferred.DeferredSectionMesh.DeferredCapture;
import com.dhj.actinium.world.cloned.DeferredSlice;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainCleanup;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildBuffers;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobTyped;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Owns the deferred half of the chunk build pipeline: the pool of build buffers, section snapshots
 * and vertex captures that travel between the render thread and the build threads, and the two
 * queues of meshes waiting for their render-thread capture.
 *
 * <p>Lifecycle of one mesh: {@link #submit(DeferredSectionMesh)} counts it as pending, the render
 * thread captures it ({@link #runImportant()} for important sections, the shared {@link #runNext()}
 * task for the rest), and the finish job returns it here, where it is released and delivered as a
 * build result. {@link #inFlight} is the single set that decides who releases a mesh, so a mesh is
 * released exactly once even when a shutdown races a finishing job.</p>
 *
 * <p>Threading: the render thread calls every method except {@link #submit} and {@link #finished},
 * which build threads call.</p>
 */
public final class DeferredMeshScheduler {
    static final Logger LOGGER = LogManager.getLogger("Actinium/DeferredMeshScheduler");

    /**
     * Priority of a finish job. Finishes hold pooled buffers and a section snapshot, so they always
     * run before the distance-prioritised rebuilds and sorts, and after the important ones.
     */
    private static final long FINISH_PRIORITY = -1L;

    private static final Comparator<DeferredSectionMesh> NEAREST_FIRST =
            Comparator.comparingLong(mesh -> mesh.priority);
    private static final int CAPTURES_PER_WORKER = 2;
    private static final int MIN_FREE_PER_WORKER = 2;

    private final ChunkBuilder builder;
    private final Consumer<Runnable> mainThreadQueue;
    private final Consumer<Runnable> mainThreadUnqueue;
    private final Queue<ChunkJobResult<? extends ChunkTaskOutput>> results;
    private final Consumer<ChunkJobResult<? extends ChunkTaskOutput>> resultSink;
    private final ObjectPool<ChunkBuildBuffers> buffers;
    private final ObjectPool<DeferredSlice> slices;
    private final ObjectPool<DeferredCapture> captures;
    private final ConcurrentLinkedQueue<DeferredSectionMesh> important = new ConcurrentLinkedQueue<>();
    private final PriorityBlockingQueue<DeferredSectionMesh> normal = new PriorityBlockingQueue<>(11, NEAREST_FIRST);
    private @Nullable NormalCaptures waiting;
    private final Set<DeferredSectionMesh> inFlight = ConcurrentHashMap.newKeySet();
    private final Runnable runNext = this::runNext;
    private final AtomicInteger pending = new AtomicInteger();
    private final AtomicInteger pendingNormalCapture = new AtomicInteger();
    private final AtomicBoolean normalCaptureQueued = new AtomicBoolean();
    private final int minFree;

    private volatile boolean destroyed;
    @Nullable
    private volatile TerrainPipeline terrainPipeline;
    private volatile boolean frameCaptures;
    private long lastCaptureFrame = Long.MIN_VALUE;
    private boolean frameCaptureActive;
    private boolean captureInProgress;
    private boolean timeBudgeted;
    private long captureDeadline;
    private long retainedBoundary;
    private boolean preferOldest;
    private double nanosPerCaptureUnit;

    /**
     * @param config render pass configuration of the pooled build buffers
     * @param builder executor the finish jobs are scheduled on
     * @param sliceFactory creates an empty snapshot when the pool has none
     * @param mainThreadQueue hands a task to the render thread
     * @param mainThreadUnqueue removes every queued occurrence of a task by reference from the render thread queue
     * @param results queue the finished build results are delivered to
     */
    public DeferredMeshScheduler(RenderPassConfiguration<?> config, ChunkBuilder builder,
                                 Supplier<? extends DeferredSlice> sliceFactory,
                                 Consumer<Runnable> mainThreadQueue, Consumer<Runnable> mainThreadUnqueue,
                                 Queue<ChunkJobResult<? extends ChunkTaskOutput>> results) {
        this.builder = builder;
        this.mainThreadQueue = mainThreadQueue;
        this.mainThreadUnqueue = mainThreadUnqueue;
        this.results = results;
        this.resultSink = results::add;

        int workers = Math.max(1, builder.getTotalThreadCount());
        this.minFree = workers * MIN_FREE_PER_WORKER;
        this.buffers = new ObjectPool<>(() -> new ChunkBuildBuffers(config), ChunkBuildBuffers::destroy, Integer.MAX_VALUE);
        this.slices = new ObjectPool<>(sliceFactory::get, DeferredSlice::releaseContext, Integer.MAX_VALUE);
        this.captures = new ObjectPool<>(DeferredCapture::new, DeferredCapture::dispose, workers * CAPTURES_PER_WORKER);
    }

    /** Bind the managed renderer before its first worker submission. Native renderers keep their existing dispatch. */
    public void bindFrameCaptures(TerrainPipeline pipeline) {
        this.terrainPipeline = pipeline;
        this.frameCaptures = true;
    }

    /** Freeze the normal inbox on the first terrain setup of a real game loop, or once per loading-screen setup. */
    public boolean beginFrameCapture(long frame) {
        if (!this.frameCaptures || this.destroyed || this.frameCaptureActive
            || frame >= 0 && frame == this.lastCaptureFrame) return false;
        this.lastCaptureFrame = frame;
        this.frameCaptureActive = true;
        try {
            boolean previouslyTimed = this.timeBudgeted;
            this.captureDeadline = this.terrainPipeline.captureDeadlineNanos();
            this.timeBudgeted = this.captureDeadline != 0;
            if (this.waiting != null || !this.normal.isEmpty()) this.receiveNormal();
            if (this.timeBudgeted) {
                this.retainedBoundary = 0;
            } else if (previouslyTimed && this.waiting != null) {
                // A provider can switch between managed and native requests without replacing the renderer.
                this.waiting.discardObsolete(true, this);
                this.retainedBoundary = this.waiting.arrivalBoundary();
            }
            if (!this.timeBudgeted && !this.hasRetainedTail()) this.resetCaptureEstimate();
            return true;
        } catch (RuntimeException | Error failure) {
            this.frameCaptureActive = false;
            throw failure;
        }
    }

    public void endFrameCapture(boolean batch) {
        if (batch) this.frameCaptureActive = false;
    }

    /** Account for deferred meshes no longer present in the builder's scheduling queue. */
    public int normalRebuildBudget(int builderBudget) {
        return this.timeBudgeted || this.hasRetainedTail()
                ? Math.max(0, builderBudget - this.pendingNormalCapture.get()) : builderBudget;
    }

    private boolean hasRetainedTail() {
        return this.retainedBoundary != 0 && this.waiting != null && this.waiting.hasBefore(this.retainedBoundary);
    }

    private void resetCaptureEstimate() {
        this.retainedBoundary = 0;
        this.preferOldest = false;
        this.nanosPerCaptureUnit = 0;
    }

    /** {@return pooled buffers for a section that is being captured on the render thread} */
    public ChunkBuildBuffers acquireBuffers() {
        return this.buffers.acquire();
    }

    /** {@return pooled snapshot for a section that is being captured on the render thread} */
    public DeferredSlice acquireSlice() {
        return this.slices.acquire();
    }

    /**
     * Returns scratch buffers that did not transfer to a mesh, including direct completion when
     * a conservative deferred mask produced no render-thread work.
     */
    public void releaseBuffers(ChunkBuildBuffers buffers) {
        Throwable failure = releaseBuffers(buffers, null);
        if (failure != null) throw asReleaseFailure(failure);
    }

    /** Queues a mesh for its render-thread capture and counts it as pending. */
    public void submit(DeferredSectionMesh mesh) {
        this.pending.incrementAndGet();
        boolean managedNormal = this.frameCaptures && !mesh.important;
        if (managedNormal) this.pendingNormalCapture.incrementAndGet();
        if (mesh.terrainTask != null && this.terrainPipeline == null) {
            this.terrainPipeline = mesh.terrainTask.pipeline();
        }

        try {
            if (mesh.terrainTask != null) mesh.terrainTask.work().queued(TerrainWork.Phase.CAPTURE);
            if (mesh.important) {
                this.important.add(mesh);
            } else {
                this.normal.add(mesh);
            }
        } catch (RuntimeException | Error failure) {
            this.pending.decrementAndGet();
            if (managedNormal) this.pendingNormalCapture.decrementAndGet();
            throw failure;
        }
        if (!mesh.important && !this.frameCaptures) {
            try {
                this.scheduleNextNormalCapture();
            } catch (RuntimeException | Error failure) {
                if (this.normal.remove(mesh)) {
                    this.pending.decrementAndGet();
                    throw failure;
                }
                LOGGER.error("Capture dispatch failed after the mesh left the deferred queue", failure);
            }
        }
    }

    /** Returns the staged mesh when its BUILD scope failed before submission. */
    public void releaseUnsubmitted(DeferredSectionMesh mesh, Throwable failure) {
        Throwable releaseFailure = this.releaseResources(mesh);
        if (releaseFailure != null && failure != releaseFailure) {
            failure.addSuppressed(releaseFailure);
        }
    }

    /**
     * Captures every important mesh and waits for their finishes. Called on the render thread once
     * per frame; an empty queue returns without waiting.
     */
    public void runImportant() {
        if (this.important.isEmpty()) {
            return;
        }

        ChunkJobCollector collector = new ChunkJobCollector(Integer.MAX_VALUE, this.resultSink);
        DeferredSectionMesh mesh;

        TerrainOrder order = this.captureOrder(true);
        if (!reorders(order)) {
            while ((mesh = this.important.poll()) != null) {
                run(mesh, collector, order);
            }
        } else {
            ObjectArrayList<DeferredSectionMesh> batch = new ObjectArrayList<>();
            while (!this.important.isEmpty()) {
                while ((mesh = this.important.poll()) != null) {
                    batch.add(mesh);
                }
                this.rankCaptureSlots(batch, order);
                for (DeferredSectionMesh entry : batch) {
                    run(entry, collector, order);
                }
                batch.clear();
            }
        }

        collector.awaitCompletion(this.builder);
    }

    /** An immediate view must not borrow the context currently capturing another section. */
    public boolean canRunVisible() {
        return !this.captureInProgress && !this.destroyed;
    }

    /** Capture the current view's previously submitted ordinary work without extending the frozen frame batch. */
    public void runVisible(Set<TerrainTask> selected) {
        if (!this.canRunVisible()) return;
        ObjectArrayList<DeferredSectionMesh> batch = new ObjectArrayList<>();
        Predicate<DeferredSectionMesh> matches = mesh -> selected.contains(mesh.terrainTask);
        if (this.waiting != null) this.waiting.takeMatching(matches, batch);
        for (DeferredSectionMesh mesh : this.normal) {
            if (matches.test(mesh) && this.normal.remove(mesh)) batch.add(mesh);
        }
        if (batch.isEmpty()) return;
        batch.sort(NEAREST_FIRST);
        TerrainOrder order = this.captureOrder(true);
        if (reorders(order)) this.rankCaptureSlots(batch, order);
        ChunkJobCollector collector = new ChunkJobCollector(Integer.MAX_VALUE, this.resultSink);
        for (DeferredSectionMesh mesh : batch) {
            this.run(mesh, collector, order);
        }
        collector.awaitCompletion(this.builder);
    }

    /** Stops the capture of new meshes; the meshes already queued are released by {@link #releaseOrphans()}. */
    public void markDestroyed() {
        this.destroyed = true;
    }

    /** After the executor stops, release captures that never reached a finish job and close their pools. */
    public void releaseOrphans() {
        this.mainThreadUnqueue.accept(this.runNext);

        DeferredSectionMesh mesh;

        while ((mesh = this.important.poll()) != null) {
            releaseOrphan(mesh, "scheduler_shutdown");
        }

        while ((mesh = this.normal.poll()) != null) {
            releaseOrphan(mesh, "scheduler_shutdown");
        }
        if (waiting != null) {
            while ((mesh = waiting.poll(null)) != null) releaseOrphan(mesh, "scheduler_shutdown");
        }

        for (DeferredSectionMesh orphan : this.inFlight) {
            if (this.inFlight.remove(orphan)) {
                releaseOrphan(orphan, "scheduler_shutdown");
            }
        }

        if (this.terrainPipeline != null) {
            try (var cleanup = new TerrainCleanup()) {
                cleanup.run(this.captures::close);
                cleanup.run(this.slices::close);
                cleanup.run(this.buffers::close);
            }
        } else {
            this.captures.close();
            this.slices.close();
            this.buffers.close();
        }
    }

    /** {@return meshes submitted but not yet captured or released} */
    public int pendingCount() {
        return this.pending.get();
    }

    /** {@return captured meshes whose finish job has not been consumed yet} */
    public int finishingCount() {
        return this.inFlight.size();
    }

    /** {@return snapshots currently available for reuse} */
    public int freeSliceCount() {
        return this.slices.freeCount();
    }

    /** Drops pooled resources the recent usage peak cannot need again. Called once per frame. */
    public void trimPools() {
        long now = System.nanoTime();
        this.slices.trim(now, this.minFree);
        this.buffers.trim(now, this.minFree);
    }

    /**
     * Consumes the result of a finish job: merges the timing, releases the mesh and delivers the
     * result. A release failure is reported as a failure result instead of escaping, because this
     * runs as a job consumer on a build thread.
     */
    void finished(DeferredSectionMesh mesh, @Nullable ChunkJobResult<ChunkBuildOutput> result,
                  @Nullable ChunkJobCollector collector) {
        ChunkJobResult<ChunkBuildOutput> out = result;

        if (this.inFlight.remove(mesh)) {
            ChunkJobResult<ChunkBuildOutput> completed = mergeTiming(result, mesh);
            out = completed;

            try {
                release(mesh);
            } catch (Throwable releaseFailure) {
                mesh.captureEvent("deferred_release_failed", Map.of("exception", releaseFailure.getClass().getName(),
                    "message", String.valueOf(releaseFailure.getMessage())));
                if (completed instanceof ChunkJobResult.Failure<ChunkBuildOutput> failure) {
                    out = mergeFailure(failure, releaseFailure);
                } else {
                    ChunkJobResult.Failure<ChunkBuildOutput> failure = new ChunkJobResult.Failure<>(releaseFailure);
                    try {
                        discardMesh(completed);
                    } catch (Throwable discardFailure) {
                        failure = mergeFailure(failure, discardFailure);
                    }
                    out = failure;
                }
            }
            if (mesh.terrainTask != null && !(out instanceof ChunkJobResult.Success<?>)) {
                mesh.terrainTask.abandon(out instanceof ChunkJobResult.Failure<?> failure ? failure.throwable() : null);
                out = null;
            }
        } else {
            LOGGER.debug("Dropping the result of a deferred mesh that was released as an orphan");
            mesh.captureEvent("deferred_result_discarded", Map.of("reason", "released_as_orphan"));
            try {
                discardMesh(out);
            } catch (Throwable discardFailure) {
                LOGGER.error("Failed to free a late deferred build result", discardFailure);
            }
            out = null;
        }

        if (collector != null) {
            if (mesh.terrainTask == null) collector.onJobFinished(out);
            else collector.onTerrainJobFinished(out);
        } else if (out != null) {
            this.results.add(out);
        }
    }

    /** Frees the mesh data of a build output that a release failure replaced, so the failure path keeps no native geometry. */
    private static void discardMesh(@Nullable ChunkJobResult<ChunkBuildOutput> result) {
        if (result instanceof ChunkJobResult.Success<ChunkBuildOutput> success) {
            success.output().delete();
        }
    }

    /** Native scheduler update. */
    public void update() {
        update(false);
    }

    /** Advance important work every setup; managed normal work consumes only the frame's frozen inbox. */
    public void update(boolean frameBatch) {
        trimPools();
        runImportant();
        if (this.frameCaptures) {
            if (frameBatch && !this.destroyed) this.runFrameCaptures();
            return;
        }
        trimNormalQueue();

        if (!this.destroyed && (!this.normal.isEmpty() || waiting != null && waiting.size() != 0)) {
            scheduleNextNormalCapture();
        }
    }

    /** Capture a prefix of the frozen inbox, retaining complete sections across frame deadlines. */
    private void runFrameCaptures() {
        NormalCaptures ready = this.waiting;
        if (ready == null || ready.size() == 0) return;
        boolean preserve = this.timeBudgeted || this.hasRetainedTail();
        ready.discardObsolete(!preserve && ready.size() > this.minFree, this);
        TerrainOrder order = this.captureOrder(false);
        TerrainOrder ranking = reorders(order) ? order : null;
        long deadline = this.captureDeadline;
        int limit = deadline == 0 ? this.minFree : Integer.MAX_VALUE;
        int captured = 0;
        while (captured < limit && !this.destroyed) {
            if (deadline != 0 && captured != 0 && deadline - System.nanoTime() <= 0) break;
            var row = ready.next(ranking, preserve && captured == 0 && this.preferOldest);
            if (row == null) break;
            boolean firstProgress = deadline != 0 && captured == 0;
            boolean overdue = false;
            if (deadline != 0) {
                long remaining = deadline - System.nanoTime();
                overdue = remaining <= 0 || this.nanosPerCaptureUnit * row.mesh.captureUnits() > remaining;
                if (!firstProgress && overdue) break;
                if (firstProgress) {
                    if (row.obsolete()) {
                        ready.take(row);
                        this.discardInvalid(row.mesh, row.failure);
                        continue;
                    }
                    if (!this.terrainPipeline.allowCaptureProgress(overdue)) break;
                }
            }
            DeferredSectionMesh mesh = ready.take(row);
            if (this.discardObsolete(mesh)) continue;
            long started = preserve ? System.nanoTime() : 0;
            boolean attempted = run(mesh, null, order, firstProgress, overdue);
            if (preserve) {
                if (!attempted) {
                    if (deadline == 0) captured++;
                    continue;
                }
                long elapsed = Math.max(mesh.mainNanos, System.nanoTime() - started);
                double rate = (double) elapsed / mesh.captureUnits();
                if (this.nanosPerCaptureUnit == 0) this.nanosPerCaptureUnit = rate;
                else this.nanosPerCaptureUnit += (rate - this.nanosPerCaptureUnit) * 0.25;
                // Reserve the first capture of alternating productive frames for the oldest waiter.
                if (captured == 0) this.preferOldest = !this.preferOldest;
            }
            captured++;
        }
        if (!this.timeBudgeted && !this.hasRetainedTail()) {
            this.resetCaptureEstimate();
            ready.trim(this.minFree, ranking, this::retryTrimmed);
        }
    }

    /**
     * Bounds the normal queue by client rank when available, otherwise by native distance.
     * Trimmed meshes retry on a later frame.
     */
    private void trimNormalQueue() {
        if (normal.isEmpty() && (waiting == null || waiting.size() == 0)) return;
        if (terrainPipeline != null) {
            NormalCaptures ready = receiveNormal();
            ready.discardObsolete(ready.size() > minFree, this);
            if (ready.size() > minFree) {
                TerrainOrder order = captureOrder(false);
                ready.trim(minFree, reorders(order) ? order : null, this::retryTrimmed);
            }
            return;
        }
        // PriorityBlockingQueue drains in poll order. Iterator removal shifts the entire tail in fastutil 7.
        ObjectArrayList<DeferredSectionMesh> live = new ObjectArrayList<>(this.normal.size());
        this.normal.drainTo(live);
        int liveSize = 0;
        for (int i = 0; i < live.size(); i++) {
            var mesh = live.get(i);
            if (!discardObsolete(mesh)) live.set(liveSize++, mesh);
        }

        final Object[] liveArray = live.elements();
        int kept = 0;
        for (int index = 0; index < liveSize; index++) {
            DeferredSectionMesh mesh = (DeferredSectionMesh) liveArray[index];

            if (mesh.terrainTask != null && this.discardObsolete(mesh)) {
                continue;
            }
            if (kept < this.minFree) {
                this.normal.add(mesh);
                kept++;
            } else {
                retryTrimmed(mesh);
            }
        }
    }

    /** Releases a mesh the queue had no room for and asks its handler to rebuild the section later. */
    private void retryTrimmed(DeferredSectionMesh mesh) {
        releaseOrphan(mesh, "queue_trimmed");

        try {
            mesh.retryLater();
        } catch (Throwable retryFailure) {
            LOGGER.error("Failed to reschedule a trimmed deferred section", retryFailure);
        }
    }

    /**
     * Captures at most one live mesh from the normal queue each time the render thread runs it.
     */
    private void runNext() {
        try {
            DeferredSectionMesh mesh;
            TerrainOrder order = this.captureOrder(false);

            TerrainOrder ranking = reorders(order) ? order : null;
            while ((mesh = this.pollCapture(ranking)) != null) {
                if (this.discardObsolete(mesh)) {
                    continue;
                }

                run(mesh, null, order);
                return;
            }
        } finally {
            this.normalCaptureQueued.set(false);
        }
    }

    private boolean discardObsolete(DeferredSectionMesh mesh) {
        try {
            if (!mesh.isObsolete()) {
                return false;
            }
        } catch (Throwable failure) {
            discardInvalid(mesh, failure);
            return true;
        }
        discardInvalid(mesh, null);
        return true;
    }

    void discardInvalid(DeferredSectionMesh mesh, @Nullable Throwable failure) {
        if (failure != null) {
            if (mesh.terrainTask != null) {
                releaseOrphan(mesh, "validity_check_failed", failure);
            } else {
                releaseOrphan(mesh, "validity_check_failed");
                this.results.add(new ChunkJobResult.Failure<ChunkBuildOutput>(failure));
            }
        } else {
            releaseOrphan(mesh, "obsolete");
        }
    }

    @Nullable
    private TerrainOrder captureOrder(boolean important) {
        TerrainPipeline pipeline = this.terrainPipeline;
        if (pipeline == null || this.destroyed) {
            return null;
        }
        try {
            return pipeline.order(TerrainOrder.Stage.DEFERRED, important);
        } catch (Throwable failure) {
            LOGGER.error("Could not obtain deferred mesh order", failure);
            return null;
        }
    }

    private static boolean reorders(@Nullable TerrainOrder order) {
        try {
            return order != null && order.reorders();
        } catch (Throwable failure) {
            LOGGER.error("Could not obtain deferred mesh ordering policy", failure);
            return false;
        }
    }

    private NormalCaptures receiveNormal() {
        if (waiting == null) waiting = new NormalCaptures();
        waiting.receive(normal);
        return waiting;
    }

    @Nullable
    private DeferredSectionMesh pollCapture(@Nullable TerrainOrder order) {
        if (terrainPipeline == null) return normal.poll();
        return receiveNormal().poll(order);
    }

    private void rankCaptureSlots(ObjectArrayList<DeferredSectionMesh> live, TerrainOrder order) {
        ObjectArrayList<RankedMesh> ranked = new ObjectArrayList<>();
        int groupStart = 0;
        TerrainTask previous = null;
        try {
            for (int index = 0; index < live.size(); index++) {
                DeferredSectionMesh mesh = live.get(index);
                var task = mesh.terrainTask;
                if (task == null || mesh.isObsolete()) {
                    previous = null;
                    continue;
                }
                // Immediate builds can share the blocking capture queue with important rebuilds.
                if (previous == null || previous.type().isImportant() != task.type().isImportant()) groupStart = index;
                ranked.add(new RankedMesh(mesh, groupStart, rank(order, mesh)));
                previous = task;
            }
        } catch (Throwable failure) {
            LOGGER.error("Could not rank deferred meshes", failure);
            return;
        }

        ranked.sort(Comparator.comparingInt(RankedMesh::groupStart).thenComparingLong(RankedMesh::rank)
            .thenComparingLong(entry -> serial(entry.mesh())));
        int next = 0;
        for (var entry : ranked) {
            next = Math.max(next, entry.groupStart());
            live.set(next++, entry.mesh());
        }
    }

    private static long rank(TerrainOrder order, DeferredSectionMesh mesh) {
        TerrainTask task = mesh.terrainTask;
        long priority = mesh.important ? Long.MIN_VALUE : mesh.priority;
        return order.rank(task.section(), task.type(), task.work(), priority, task.serial());
    }

    private static long serial(DeferredSectionMesh mesh) {
        return mesh.terrainTask.serial();
    }

    private record RankedMesh(DeferredSectionMesh mesh, int groupStart, long rank) {}

    /** Keeps one normal capture in the render queue instead of draining a whole build burst in one pass. */
    private void scheduleNextNormalCapture() {
        if (this.normalCaptureQueued.compareAndSet(false, true)) {
            try {
                this.mainThreadQueue.accept(this.runNext);
            } catch (RuntimeException | Error failure) {
                this.normalCaptureQueued.set(false);
                throw failure;
            }
        }
    }

    /**
     * Captures, submits and, when either step fails, releases one mesh. Everything this method runs
     * happens on the render thread, so it must not let an exception escape: a capture that throws or
     * a build executor that already shut down becomes a failure result instead of aborting the frame.
     */
    private boolean run(DeferredSectionMesh mesh, @Nullable ChunkJobCollector collector, @Nullable TerrainOrder order) {
        return run(mesh, collector, order, false, false);
    }

    private boolean run(DeferredSectionMesh mesh, @Nullable ChunkJobCollector collector, @Nullable TerrainOrder order,
                        boolean firstProgress, boolean overdue) {
        ChunkJobResult<ChunkBuildOutput> failure;
        boolean previousCapture = this.captureInProgress;
        this.captureInProgress = true;
        try {
            failure = captureAndSubmit(mesh, collector, order, firstProgress, overdue);
        } catch (Throwable t) {
            failure = new ChunkJobResult.Failure<>(t);
        } finally {
            this.captureInProgress = previousCapture;
        }

        if (failure != null && mesh.terrainTask == null) {
            deliver(failure, collector);
        }
        return mesh.captureAttempted;
    }

    /**
     * Captures the mesh and hands its finish to the executor.
     *
     * @return the failure to report when the mesh was not submitted, or {@code null} once the finish
     *         job owns the mesh
     */
    @Nullable
    private ChunkJobResult.Failure<ChunkBuildOutput> captureAndSubmit(DeferredSectionMesh mesh,
            @Nullable ChunkJobCollector collector, @Nullable TerrainOrder order, boolean firstProgress, boolean overdue) {
        ChunkJobResult.Failure<ChunkBuildOutput> failure = null;
        boolean scheduled = false;

        try {
            if (!this.destroyed && !mesh.isObsolete()) {
                if (mesh.terrainTask != null) {
                    mesh.terrainTask.work().claimed(TerrainWork.Phase.CAPTURE);
                    if (order != null) order.claimed(mesh.terrainTask.work());
                }
                mesh.capture = this.captures.acquire();
                if (firstProgress) this.terrainPipeline.captureProgress(overdue);
                mesh.captureAttempted = true;
                failure = captureFailure(mesh);

                if (failure == null && (mesh.terrainTask == null || !mesh.isObsolete())) {
                    mesh.captureEvent("deferred_capture_completed", Map.of());
                    DeferredFinishTask task = new DeferredFinishTask(mesh, this, collector);
                    this.inFlight.add(mesh);
                    this.transferNormalCapture(mesh);
                    ChunkJobTyped<DeferredFinishTask, ChunkBuildOutput> job =
                            this.builder.scheduleTask(task, mesh.important, FINISH_PRIORITY, task);
                    scheduled = true;
                    if (mesh.terrainTask != null) mesh.terrainTask.bindDeferredFinish(job);

                    if (collector != null) {
                        collector.addSubmittedJob(job);
                    }
                }
            } else {
                mesh.captureEvent("deferred_discarded", Map.of("reason", this.destroyed ? "scheduler_shutdown" : "obsolete"));
            }
        } catch (Throwable captureFailure) {
            failure = new ChunkJobResult.Failure<>(captureFailure);
        } finally {
            if (!scheduled) {
                this.inFlight.remove(mesh);

                try {
                    release(mesh);
                } catch (Throwable releaseFailure) {
                    failure = mergeFailure(failure, releaseFailure);
                }
                if (mesh.terrainTask != null) {
                    mesh.terrainTask.abandon(failure == null ? null : failure.throwable());
                }
            }
        }

        if (failure != null) {
            Throwable cause = failure.throwable();
            mesh.captureEvent("deferred_capture_failed", Map.of("exception", cause.getClass().getName(),
                "message", String.valueOf(cause.getMessage())));
        }
        return failure;
    }

    /**
     * Runs the render-thread capture of {@code mesh}. The handler may only report a failure; a
     * successful capture result would describe a mesh that was never finished, so it is rejected
     * before it can reach the upload path of already released buffers.
     */
    @Nullable
    private static ChunkJobResult.Failure<ChunkBuildOutput> captureFailure(DeferredSectionMesh mesh) {
        ChunkJobResult<ChunkBuildOutput> result = mesh.capture();

        if (result == null) {
            return null;
        }

        if (result instanceof ChunkJobResult.Failure<ChunkBuildOutput> failure) {
            return failure;
        }

        discardMesh(result);
        throw new IllegalStateException("captureDeferred returned a successful result; the mesh was never finished");
    }

    private void deliver(ChunkJobResult<ChunkBuildOutput> failure, @Nullable ChunkJobCollector collector) {
        if (collector != null) {
            collector.onJobSkipped(failure);
        } else {
            this.results.add(failure);
        }
    }

    private void releaseOrphan(DeferredSectionMesh mesh, String reason) {
        this.releaseOrphan(mesh, reason, null);
    }

    private void releaseOrphan(DeferredSectionMesh mesh, String reason, @Nullable Throwable failure) {
        mesh.captureEvent("deferred_discarded", Map.of("reason", reason));
        try {
            release(mesh);
        } catch (Throwable releaseFailure) {
            LOGGER.error("Failed to release a discarded deferred mesh", releaseFailure);
            failure = merge(failure, releaseFailure);
        }
        if (mesh.terrainTask != null) {
            mesh.terrainTask.abandon(failure);
        }
    }

    /**
     * Returns the buffers, snapshot and capture of a mesh and counts it as no longer pending. Every
     * resource is released even when an earlier one throws, so a failing buffer reset cannot strand
     * the snapshot or the capture of the same mesh, and the pending count always drops exactly once.
     */
    private void release(DeferredSectionMesh mesh) {
        Throwable failure;
        try {
            failure = this.releaseResources(mesh);
        } finally {
            this.transferNormalCapture(mesh);
            this.pending.decrementAndGet();
        }

        if (failure != null) {
            throw asReleaseFailure(failure);
        }
    }

    private void transferNormalCapture(DeferredSectionMesh mesh) {
        if (this.frameCaptures && !mesh.important && !mesh.normalTransferred) {
            mesh.normalTransferred = true;
            this.pendingNormalCapture.decrementAndGet();
        }
    }

    @Nullable
    private Throwable releaseResources(DeferredSectionMesh mesh) {
        DeferredCapture capture = mesh.capture;
        mesh.capture = null;

        Throwable failure = releaseBuffers(mesh.buffers, null);
        failure = releaseSlice(mesh.slice, failure);
        if (capture != null) {
            failure = releaseCapture(capture, failure);
        }
        return failure;
    }

    /** Resets and returns the build buffers, keeping an earlier release failure instead of replacing it. */
    @Nullable
    private Throwable releaseBuffers(ChunkBuildBuffers buffers, @Nullable Throwable failure) {
        try {
            buffers.resetForTask();
        } catch (Throwable t) {
            failure = merge(failure, t);
        }

        try {
            this.buffers.release(buffers);
        } catch (Throwable t) {
            failure = merge(failure, t);
        }

        return failure;
    }

    /** Gives back the snapshot and returns the slice to the pool, merging both failures. */
    @Nullable
    private Throwable releaseSlice(DeferredSlice slice, @Nullable Throwable failure) {
        try {
            slice.releaseContext();
        } catch (Throwable t) {
            failure = merge(failure, t);
        }

        try {
            this.slices.release(slice);
        } catch (Throwable t) {
            failure = merge(failure, t);
        }

        return failure;
    }

    /** Clears the capture and returns it to the pool, merging both failures. */
    @Nullable
    private Throwable releaseCapture(DeferredCapture capture, @Nullable Throwable failure) {
        try {
            capture.clear();
        } catch (Throwable t) {
            failure = merge(failure, t);
        }

        try {
            this.captures.release(capture);
        } catch (Throwable t) {
            failure = merge(failure, t);
        }

        return failure;
    }

    @Nullable
    private static ChunkJobResult<ChunkBuildOutput> mergeTiming(@Nullable ChunkJobResult<ChunkBuildOutput> result,
                                                               DeferredSectionMesh mesh) {
        if (result instanceof ChunkJobResult.Success<ChunkBuildOutput> success) {
            return new ChunkJobResult.Success<>(success.output(), mesh.totalNanos() + success.executionTimeNanos());
        }

        return result;
    }

    /**
     * Merges the release failure of a mesh that was never submitted into the failure that made the
     * scheduler drop it, so neither exception is lost.
     */
    private static ChunkJobResult.Failure<ChunkBuildOutput> mergeFailure(
            @Nullable ChunkJobResult.Failure<ChunkBuildOutput> failure, Throwable releaseFailure) {
        if (failure == null) {
            return new ChunkJobResult.Failure<>(releaseFailure);
        }

        if (failure.throwable() != releaseFailure) {
            failure.throwable().addSuppressed(releaseFailure);
        }

        return failure;
    }

    private static Throwable merge(@Nullable Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }

        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }

    private static RuntimeException asReleaseFailure(Throwable failure) {
        if (failure instanceof RuntimeException runtime) {
            return runtime;
        }

        if (failure instanceof Error error) {
            throw error;
        }

        return new RuntimeException("Failed to release a deferred mesh", failure);
    }
}
