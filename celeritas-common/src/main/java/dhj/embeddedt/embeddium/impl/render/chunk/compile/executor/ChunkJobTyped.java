package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderSortTask;

import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

public class ChunkJobTyped<TASK extends ChunkBuilderTask<OUTPUT>, OUTPUT>
        implements ChunkJob
{
    private final TASK task;
    private final Consumer<@Nullable ChunkJobResult<OUTPUT>> consumer;

    private volatile boolean cancelled;
    private volatile boolean started;
    private final long submittedFrame = RenderFrames.current();
    private final boolean submissionTimed = RenderProfiling.isEnabled();
    private final long submittedNanos = submissionTimed ? System.nanoTime() : 0;

    // Ordering keys assigned by ChunkJobQueue when the job is enqueued. Only accessed under the queue's lock.
    long priority;
    long sequence;

    ChunkJobTyped(TASK task, Consumer<@Nullable ChunkJobResult<OUTPUT>> consumer) {
        this.task = task;
        this.consumer = consumer;
        RenderProfiling.add(ProfileCounter.CHUNK_JOBS_SUBMITTED, 1);
    }

    @Override
    public boolean isCancelled() {
        return this.cancelled;
    }

    @Override
    public void setCancelled() {
        this.cancelled = true;
    }

    @Override
    public void execute(ChunkBuildContext context) {
        ChunkJobResult<OUTPUT> result = null;

        if (!this.cancelled) {
            this.started = true;

            long startTime = System.nanoTime();
            long cpuToken = RenderProfiling.beginCpu(this.task instanceof ChunkBuilderSortTask
                ? ProfilePoint.CHUNK_SORT : ProfilePoint.CHUNK_BUILD, this.submittedFrame,
                this.submissionTimed ? startTime - this.submittedNanos : -1);

            try {
                var output = this.task.execute(context, this);

                // A null output means the task was cancelled while executing
                if (output != null) {
                    result = new ChunkJobResult.Success<>(output, System.nanoTime() - startTime);
                    RenderProfiling.add(ProfileCounter.CHUNK_JOBS_COMPLETED, 1);
                } else {
                    RenderProfiling.add(ProfileCounter.CHUNK_JOBS_CANCELLED, 1);
                }
            } catch (Throwable throwable) {
                result = new ChunkJobResult.Failure<>(throwable);
                ChunkBuilder.LOGGER.error("Chunk build failed", throwable);
                RenderProfiling.add(ProfileCounter.CHUNK_JOBS_FAILED, 1);
            } finally {
                RenderProfiling.endCpu(cpuToken);
            }
        }

        try {
            if (!this.started) {
                RenderProfiling.add(ProfileCounter.CHUNK_JOBS_CANCELLED, 1);
                // Cancelled before the executor could start it: the task never reached execute, so it
                // still holds whatever it acquired when it was created and has to give that back.
                this.task.releaseUnstartedContext();
            }

            this.consumer.accept(result);
        } catch (Throwable throwable) {
            throw new RuntimeException("Exception while consuming result", throwable);
        }
    }

    @Override
    public boolean isStarted() {
        return this.started;
    }
}
