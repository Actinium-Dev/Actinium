package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

class ChunkJobQueue {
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
    private volatile @Nullable TerrainPipeline terrainPipeline;
    private @Nullable TerrainClaimIndex indexed;

    @Nullable TerrainPipeline getTerrainPipeline() {
        return this.terrainPipeline;
    }

    void setTerrainPipeline(TerrainPipeline pipeline) {
        synchronized (jobs) {
            if (indexed != null || !jobs.isEmpty()) throw new IllegalStateException("Bind a terrain pipeline before scheduling work");
            indexed = new TerrainClaimIndex(pipeline, jobs);
            terrainPipeline = pipeline;
        }
    }

    public boolean isRunning() {
        return this.isRunning.get();
    }

    public void add(ChunkJobTyped<?, ?> job, long priority) {
        synchronized (jobs) {
            if (!isRunning()) throw new IllegalStateException("Queue is no longer running");
            job.priority = priority;
            job.sequence = nextSequence++;
            if (indexed == null) {
                jobs.add(job);
            } else {
                indexed.add(job, priority);
                // Shutdown cannot drain an indexed job before its permit is visible.
                semaphore.release();
                return;
            }
        }
        semaphore.release();
    }

    public @Nullable ChunkJob pollJob() {
        return isRunning() && semaphore.tryAcquire() ? claimNextJob() : null;
    }

    public @Nullable ChunkJob waitForNextJob() throws InterruptedException {
        if (!isRunning()) return null;
        semaphore.acquire();
        return claimNextJob();
    }

    public boolean stealJob(ChunkJob job) {
        if (!semaphore.tryAcquire()) return false;
        boolean success;
        synchronized (jobs) {
            if (indexed == null) success = jobs.remove(job);
            else if (job instanceof ChunkJobTyped<?, ?> typed && typed.queuedIn == indexed) {
                take(typed);
                success = true;
            } else success = false;
        }
        if (!success) semaphore.release();
        else if (terrainPipeline != null && job instanceof ChunkJobTyped<?, ?> typed) checkClaim(typed, null);
        return success;
    }

    private @Nullable ChunkJob claimNextJob() {
        TerrainPipeline pipeline = terrainPipeline;
        if (pipeline == null) {
            synchronized (jobs) {
                return jobs.poll();
            }
        }
        if (!isRunning()) return null;
        TerrainOrder order;
        try {
            order = getOrder(pipeline, false);
        } catch (Error failure) {
            semaphore.release();
            throw failure;
        }
        return claim(order, null);
    }

    static @Nullable TerrainOrder getOrder(TerrainPipeline pipeline, boolean blocking) {
        try {
            return pipeline.order(TerrainOrder.Stage.CLAIM, blocking);
        } catch (RuntimeException failure) {
            ChunkBuilder.LOGGER.error("Could not obtain chunk job order", failure);
            return null;
        }
    }

    /** The collector borrows its original registration list. Only a ranked claim needs a second index. */
    final class Submitted implements AutoCloseable {
        private final ObjectArrayList<ChunkJob> registrations;
        private int cursor;
        private TerrainClaimIndex ranked;

        Submitted(ObjectArrayList<ChunkJob> registrations) {
            this.registrations = registrations;
        }

        @Nullable ChunkJob poll(@Nullable TerrainOrder order) {
            if (!isRunning() || !semaphore.tryAcquire()) return null;
            return claim(order, this);
        }

        private @Nullable ChunkJobTyped<?, ?> first() {
            while (cursor < registrations.size()) {
                if (registrations.get(cursor++) instanceof ChunkJobTyped<?, ?> job && job.queuedIn == indexed) return job;
            }
            return null;
        }

        private TerrainClaimIndex index() {
            if (ranked == null) {
                ranked = new TerrainClaimIndex(terrainPipeline, jobs);
                ranked.register(registrations, cursor, indexed);
            }
            return ranked;
        }

        @Override public void close() {
            if (ranked == null) return;
            synchronized (jobs) {
                if (ranked.root() != null) ranked.root().unregister();
            }
        }
    }

    /** The caller already owns one permit. Selection callbacks must never run under the queue lock. */
    private @Nullable ChunkJob claim(@Nullable TerrainOrder order, @Nullable Submitted submitted) {
        ChunkJobTyped<?, ?> job;
        TerrainClaimIndex.Score score = null;
        try {
            boolean reorder;
            Object key;
            try {
                reorder = order != null && order.reorders();
                key = reorder ? order.rankKey() : null;
            } catch (RuntimeException failure) {
                ChunkBuilder.LOGGER.error("Could not obtain chunk claim policy", failure);
                reorder = false;
                key = null;
                order = null;
            }
            if (!reorder) {
                synchronized (jobs) {
                    job = submitted == null ? indexed.firstCancelled() : submitted.first();
                    if (submitted == null && job == null) job = indexed.first();
                    if (job != null) take(job);
                }
            } else {
                while (true) {
                    TerrainClaimIndex.Node snapshot;
                    TerrainClaimIndex.Token token;
                    TerrainClaimIndex source;
                    ChunkJobTyped<?, ?> validation;
                    synchronized (jobs) {
                        source = submitted == null ? indexed : submitted.index();
                        if (source.root() == null) {
                            job = null;
                            break;
                        }
                        job = source.firstCancelled();
                        if (job != null) {
                            score = null;
                            take(job);
                            break;
                        }
                        token = source.token(key);
                        validation = source.nextValidation();
                        snapshot = source.borrow();
                    }
                    try {
                        score = TerrainClaimIndex.obsolete(validation);
                        if (score == null) score = snapshot.select(order, token);
                    } catch (RuntimeException | Error failure) {
                        synchronized (jobs) {
                            source.release();
                        }
                        throw failure;
                    }
                    job = score.job();
                    synchronized (jobs) {
                        source.release();
                        if (job.queuedIn != indexed) continue;
                        // A collector's registration order only shrinks. Worker priority order also admits new barriers.
                        if (!score.invalid() && submitted == null && snapshot != indexed.root() && !indexed.root().admits(job)) continue;
                        take(job);
                        break;
                    }
                }
            }
        } catch (RuntimeException | Error failure) {
            semaphore.release();
            throw failure;
        }
        if (job == null) {
            if (submitted != null) semaphore.release();
            return null;
        }
        if (score != null && score.failure() != null) job.rejectClaim(score.failure());
        else if (score != null && score.invalid()) job.setCancelled();
        else checkClaim(job, order);
        return job;
    }

    private void take(ChunkJobTyped<?, ?> job) {
        indexed.remove(job, job.priority);
        job.queuedIn = null;
        if (job.submittedTo != null) {
            job.submittedTo.remove(job, job.submittedPosition);
            job.submittedTo = null;
        }
        job.claimed = true;
    }

    private void checkClaim(ChunkJobTyped<?, ?> job, @Nullable TerrainOrder order) {
        if (job.isCancelled()) return;
        try {
            var task = job.terrainTask();
            if (task == null) return;
            if (!task.valid()) job.setCancelled();
            else if (!job.isCancelled() && order != null && task.pipeline() == terrainPipeline) order.claimed(task.work());
        } catch (RuntimeException | Error failure) {
            job.rejectClaim(failure);
        }
    }

    public Collection<ChunkJob> shutdown() {
        var list = new ObjectArrayList<ChunkJob>();
        synchronized (jobs) {
            isRunning.set(false);
            if (indexed != null) {
                // A worker can own a permit while it still borrows a root for scoring.
                indexed.drain(list);
                semaphore.drainPermits();
            }
        }
        while (semaphore.tryAcquire()) {
            synchronized (jobs) {
                var task = jobs.poll();
                if (task != null) list.add(task);
            }
        }
        semaphore.release(Runtime.getRuntime().availableProcessors());
        return list;
    }

    public int size() {
        return this.semaphore.availablePermits();
    }

    public boolean isEmpty() {
        return this.size() == 0;
    }
}
