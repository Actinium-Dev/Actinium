package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public class ChunkJobCollector {
    private final Semaphore semaphore = new Semaphore(0);
    private final Consumer<ChunkJobResult<? extends ChunkTaskOutput>> collector;
    private final ObjectArrayList<ChunkJob> submitted = new ObjectArrayList<>();

    private final int budget;

    public ChunkJobCollector(int budget, Consumer<ChunkJobResult<? extends ChunkTaskOutput>> collector) {
        this.budget = budget;
        this.collector = collector;
    }

    public void onJobFinished(@Nullable ChunkJobResult<? extends ChunkTaskOutput> result) {
        this.semaphore.release(1);
        if (result != null) {
            this.collector.accept(result);
        }
    }

    /** A blocking terrain update may drain the result queue as soon as its last permit arrives. */
    public void onTerrainJobFinished(@Nullable ChunkJobResult<? extends ChunkTaskOutput> result) {
        try {
            if (result != null) this.collector.accept(result);
        } finally {
            this.semaphore.release();
        }
    }

    /**
     * Delivers the result of a mesh whose finish was never submitted to the executor, without
     * releasing a completion permit. {@link #awaitCompletion(ChunkBuilder)} only waits for submitted
     * jobs, so a skipped result must not stand in for one of their permits.
     */
    public void onJobSkipped(@Nullable ChunkJobResult<? extends ChunkTaskOutput> result) {
        if (result != null) {
            this.collector.accept(result);
        }
    }

    public void awaitCompletion(ChunkBuilder builder) {
        if (this.submitted.size() == 0) {
            return;
        }

        if (!builder.stealSubmittedTasks(this.submitted)) {
            final var jobCount = this.submitted.size();
            final Object[] jobArray = this.submitted.elements();
            for (int i = 0; i < jobCount; i++) {
                ChunkJob job = (ChunkJob) jobArray[i];
                if (!job.isStarted()) {
                    builder.tryStealTask(job);
                }
            }
        }

        // Acquire all the permits while running the managed block logic (to handle tasks requiring input from
        // the main thread)
        int remaining = this.submitted.size();
        BooleanSupplier isDone = () -> this.semaphore.availablePermits() > 0;

        while (remaining > 0) {
            int avail = this.semaphore.availablePermits();
            if (avail > 0) {
                int toTake = Math.min(avail, remaining);
                if (this.semaphore.tryAcquire(toTake)) {
                    remaining -= toTake;
                    continue;
                }
            }

            // otherwise, help by running a task
            builder.managedBlock(isDone);
        }
    }

    public void addSubmittedJob(ChunkJob job) {
        this.submitted.add(job);
    }

    public boolean hasSubmittedJobs() {
        return !this.submitted.isEmpty();
    }

    public boolean canOffer() {
        return (this.budget - this.submitted.size()) > 0;
    }
}
