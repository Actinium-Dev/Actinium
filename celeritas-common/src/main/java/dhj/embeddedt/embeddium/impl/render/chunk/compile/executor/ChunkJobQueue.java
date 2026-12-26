package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

class ChunkJobQueue {
    /**
     * Priority given to important jobs, which always run before any deferred job.
     */
    static final long IMPORTANT_PRIORITY = Long.MIN_VALUE;

    @SuppressWarnings("ComparatorCombinators")
    private static final Comparator<ChunkJobTyped<?, ?>> ORDER = (a, b) -> {
        int result = Long.compare(a.priority, b.priority);
        return result != 0 ? result : Long.compare(a.sequence, b.sequence);
    };

    private final PriorityQueue<ChunkJobTyped<?, ?>> jobs = new PriorityQueue<>(ORDER);
    private long nextSequence;

    private final Semaphore semaphore = new Semaphore(0);

    private final AtomicBoolean isRunning = new AtomicBoolean(true);

    @Nullable
    private volatile TerrainPipeline terrainPipeline;
    private ThreadLocal<ChunkJobTyped<?, ?>[]> claimBuffers;

    @Nullable
    TerrainPipeline getTerrainPipeline() {
        return this.terrainPipeline;
    }

    void setTerrainPipeline(TerrainPipeline pipeline) {
        this.claimBuffers = ThreadLocal.withInitial(() -> new ChunkJobTyped<?, ?>[0]);
        this.terrainPipeline = pipeline;
    }

    public boolean isRunning() {
        return this.isRunning.get();
    }

    public void add(ChunkJobTyped<?, ?> job, long priority) {
        synchronized (this.jobs) {
            if (!this.isRunning()) throw new IllegalStateException("Queue is no longer running");
            job.priority = priority;
            job.sequence = this.nextSequence++;
            this.jobs.add(job);
            if (this.terrainPipeline != null) {
                // Shutdown must not drain between publishing the job and publishing its permit.
                this.semaphore.release();
                return;
            }
        }
        this.semaphore.release();
    }

    @Nullable
    public ChunkJob pollJob() {
        if (this.isRunning() && this.semaphore.tryAcquire()) {
            return this.claimNextJob();
        } else {
            return null;
        }
    }

    @Nullable
    public ChunkJob waitForNextJob() throws InterruptedException {
        if (!this.isRunning()) {
            return null;
        }

        this.semaphore.acquire();

        return this.claimNextJob();
    }

    public boolean stealJob(ChunkJob job) {
        if (!this.semaphore.tryAcquire()) {
            return false;
        }

        boolean success;

        synchronized (this.jobs) {
            success = this.jobs.remove(job);
            if (success && this.terrainPipeline != null && job instanceof ChunkJobTyped<?, ?> typed) typed.claimed = true;
        }

        if (!success) {
            this.semaphore.release(1);
        } else if (this.terrainPipeline != null && job instanceof ChunkJobTyped<?, ?> typed) {
            checkClaim(typed, null);
        }

        return success;
    }

    @Nullable
    private ChunkJob claimNextJob() {
        TerrainPipeline pipeline = this.terrainPipeline;
        if (pipeline == null || !this.isRunning()) {
            return this.getNextTask();
        }

        TerrainOrder order;
        try {
            order = getOrder(pipeline, false);
        } catch (Error failure) {
            this.semaphore.release();
            throw failure;
        }
        if (order == null) {
            var job = this.getNextTask();
            if (job != null) checkClaim(job, null);
            return job;
        }
        return this.claim(pipeline, order, null);
    }

    @Nullable
    static TerrainOrder getOrder(TerrainPipeline pipeline, boolean blocking) {
        try {
            return pipeline.order(TerrainOrder.Stage.CLAIM, blocking);
        } catch (RuntimeException failure) {
            ChunkBuilder.LOGGER.error("Could not obtain chunk job order", failure);
            return null;
        }
    }

    @Nullable
    ChunkJob claimSubmittedJob(TerrainPipeline pipeline, TerrainOrder order, Reference2IntMap<ChunkJob> submittedPositions) {
        if (!this.isRunning() || !this.semaphore.tryAcquire()) {
            return null;
        }

        return this.claim(pipeline, order, submittedPositions);
    }

    @Nullable
    private ChunkJob claim(TerrainPipeline pipeline, TerrainOrder order, @Nullable Reference2IntMap<ChunkJob> submittedPositions) {
        JobSelection selection;
        try {
            selection = this.removeSelectedJob(pipeline, order, submittedPositions);
        } catch (RuntimeException | Error failure) {
            this.semaphore.release(1);
            throw failure;
        }
        if (selection == null) {
            if (submittedPositions != null) {
                this.semaphore.release(1);
            }
            return null;
        }

        var job = selection.job();
        if (selection.failure() != null) {
            job.rejectClaim(selection.failure());
        } else if (selection.invalid()) {
            job.setCancelled();
        } else {
            checkClaim(job, boundTask(job, pipeline) == null ? null : order);
        }
        return job;
    }

    private static void checkClaim(ChunkJobTyped<?, ?> job, @Nullable TerrainOrder order) {
        if (job.isCancelled()) return;
        try {
            var task = job.terrainTask();
            if (task == null) return;
            if (!task.valid()) job.setCancelled();
            else if (order != null) order.claimed(task.work());
        } catch (RuntimeException | Error failure) {
            job.rejectClaim(failure);
        }
    }

    @Nullable
    private JobSelection removeSelectedJob(TerrainPipeline pipeline, TerrainOrder order,
                                            @Nullable Reference2IntMap<ChunkJob> submittedPositions) {
        retry:
        while (true) {
            var candidates = claimBuffers.get();
            int count;
            long firstNewSequence;
            synchronized (this.jobs) {
                firstNewSequence = this.nextSequence;
                count = this.jobs.size();
                if (count > candidates.length) {
                    candidates = new ChunkJobTyped<?, ?>[Math.max(count, candidates.length * 2)];
                    claimBuffers.set(candidates);
                }
                this.jobs.toArray(candidates);
            }

            JobSelection selection;
            try {
                selection = selectJob(candidates, count, pipeline, order, submittedPositions);
            } finally {
                Arrays.fill(candidates, 0, count, null);
            }
            if (selection == null) {
                // Every entry in the snapshot may have been claimed while a new job arrived. A worker
                // still owns one queue permit, whereas a collector may only use its submitted subset.
                if (submittedPositions == null) {
                    synchronized (this.jobs) {
                        if (!this.jobs.isEmpty()) continue;
                    }
                }
                return null;
            }

            synchronized (this.jobs) {
                if (submittedPositions == null && !selection.invalid()) {
                    var selected = selection.job();
                    // A new sort or reserved job can split the ranked prefix without becoming the heap head.
                    if (firstNewSequence != this.nextSequence && selected.priority != IMPORTANT_PRIORITY) {
                        for (var arrived : this.jobs) {
                            if (arrived.sequence >= firstNewSequence && arrived.priority < selected.priority
                                && !sameGroup(arrived, selected, pipeline)) continue retry;
                        }
                    }
                }
                if (this.jobs.remove(selection.job())) {
                    selection.job().claimed = true;
                    return selection;
                }
            }
        }
    }

    @Nullable
    private static JobSelection selectJob(ChunkJobTyped<?, ?>[] candidates, int count, TerrainPipeline pipeline,
                                          TerrainOrder order,
                                          @Nullable Reference2IntMap<ChunkJob> submittedPositions) {
        ChunkJobTyped<?, ?> first = null;
        ChunkJobTyped<?, ?> boundary = null;
        for (int i = 0; i < count; i++) {
            var candidate = candidates[i];
            if (candidate.claimed || submittedPositions != null && submittedPositions.getInt(candidate) < 0) {
                continue;
            }
            try {
                var task = candidate.terrainTask();
                if (candidate.isCancelled() || task != null && !task.valid()) {
                    return new JobSelection(candidate, true, null);
                }
            } catch (RuntimeException | Error failure) {
                return new JobSelection(candidate, true, failure);
            }
            if (first == null) {
                first = candidate;
                continue;
            }
            // The heap array is not sorted. Track both the native head and the earliest job outside
            // its group. A new head of a different group makes the former head the new boundary.
            boolean earlier = compareNative(candidate, first, submittedPositions) < 0;
            if (!sameGroup(candidate, first, pipeline)) {
                if (earlier) boundary = first;
                else if (boundary == null || compareNative(candidate, boundary, submittedPositions) < 0) boundary = candidate;
            }
            if (earlier) first = candidate;
        }

        if (first == null) {
            return null;
        }
        if (boundTask(first, pipeline) == null) {
            return new JobSelection(first, false, null);
        }

        ChunkJobTyped<?, ?> best = null;
        long bestRank = 0;
        for (int i = 0; i < count; i++) {
            var candidate = candidates[i];
            if (candidate.claimed || submittedPositions != null && submittedPositions.getInt(candidate) < 0
                || boundary != null && compareNative(candidate, boundary, submittedPositions) >= 0) continue;
            var task = boundTask(candidate, pipeline);
            if (task == null) continue;
            try {
                long rank = order.rank(task.section(), task.type(), task.work(), candidate.priority, candidate.sequence);
                if (best == null || rank < bestRank || (rank == bestRank && candidate.sequence < best.sequence)) {
                    best = candidate;
                    bestRank = rank;
                }
            } catch (RuntimeException | Error failure) {
                return new JobSelection(candidate, true, failure);
            }
        }

        return new JobSelection(best == null ? first : best, false, null);
    }

    /** Read only immutable queue keys here. This also runs under the queue lock before a worker removes a job. */
    private static boolean sameGroup(ChunkJobTyped<?, ?> a, ChunkJobTyped<?, ?> b, TerrainPipeline pipeline) {
        if (a.priority != b.priority && (a.priority < 0 || b.priority < 0)) return false;
        if (a.deferredFinish != b.deferredFinish) return false;
        var left = boundTask(a, pipeline);
        var right = boundTask(b, pipeline);
        return left != null && right != null && left.type().isImportant() == right.type().isImportant()
            && left.type().isSort() == right.type().isSort();
    }

    private static int compareNative(ChunkJobTyped<?, ?> first, ChunkJobTyped<?, ?> second,
                                     @Nullable Reference2IntMap<ChunkJob> submittedPositions) {
        return submittedPositions == null ? ORDER.compare(first, second)
            : Integer.compare(submittedPositions.getInt(first), submittedPositions.getInt(second));
    }

    @Nullable
    private static TerrainTask boundTask(ChunkJobTyped<?, ?> job, TerrainPipeline pipeline) {
        TerrainTask task = job.terrainTask();
        return task != null && task.pipeline() == pipeline ? task : null;
    }

    private record JobSelection(ChunkJobTyped<?, ?> job, boolean invalid, @Nullable Throwable failure) {}

    @Nullable
    private ChunkJobTyped<?, ?> getNextTask() {
        synchronized (this.jobs) {
            var job = this.jobs.poll();
            if (job != null && this.terrainPipeline != null) job.claimed = true;
            return job;
        }
    }

    public Collection<ChunkJob> shutdown() {
        var list = new ObjectArrayList<ChunkJob>();

        synchronized (this.jobs) {
            this.isRunning.set(false);
            if (this.terrainPipeline != null) {
                // A ranker can be outside the lock with a permit but without a job. Claim the remaining
                // entries here so that shutdown delivers every cancellation through the local context.
                for (ChunkJobTyped<?, ?> job; (job = this.jobs.poll()) != null;) {
                    job.claimed = true;
                    list.add(job);
                }
                this.semaphore.drainPermits();
            }
        }
        if (claimBuffers != null) claimBuffers.remove();

        while (this.semaphore.tryAcquire()) {
            var task = this.getNextTask();

            if (task != null) {
                list.add(task);
            }
        }

        // force the worker threads to wake up and exit
        this.semaphore.release(Runtime.getRuntime().availableProcessors());

        return list;
    }

    public int size() {
        return this.semaphore.availablePermits();
    }

    public boolean isEmpty() {
        return this.size() == 0;
    }
}
