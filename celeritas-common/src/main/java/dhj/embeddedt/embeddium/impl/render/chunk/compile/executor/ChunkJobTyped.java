package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.Map;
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
    private final ProfilePoint profilePoint;
    private final TaskTrace profileTask;
    private final CaptureContext renderCapture;

    // Ordering keys assigned by ChunkJobQueue when the job is enqueued. Only accessed under the queue's lock.
    long priority;
    long sequence;

    ChunkJobTyped(TASK task, Consumer<@Nullable ChunkJobResult<OUTPUT>> consumer) {
        this.task = task;
        this.consumer = consumer;
        this.profilePoint = task instanceof ChunkBuilderSortTask ? ProfilePoint.CHUNK_SORT : ProfilePoint.CHUNK_BUILD;
        this.profileTask = RenderProfiling.submitTask(this.profilePoint, this.submittedFrame);
        this.renderCapture = TerrainCapture.submit(task, task instanceof ChunkBuilderSortTask ? "sort" : "build");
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
        try (CaptureScope ignored = RenderCaptures.bind(renderCapture)) {
            executeCaptured(context);
        }
    }

    private void executeCaptured(ChunkBuildContext context) {
        ChunkJobResult<OUTPUT> result = null;

        if (!this.cancelled) {
            this.started = true;

            long startTime = System.nanoTime();
            long cpuToken = RenderProfiling.beginCpu(this.profilePoint, this.submittedFrame,
                this.profileTask == null ? -1 : startTime - this.profileTask.submittedNanos(),
                this.profileTask == null ? 0 : this.profileTask.id());
            RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.EXECUTION_STARTED, cpuToken, -1);

            try {
                TerrainCapture.event("execution_started", Map.of());
                var output = this.task.execute(context, this);

                if (output != null) {
                    if (output instanceof ChunkTaskOutput chunkOutput) chunkOutput.attachProfileTask(this.profileTask);
                    result = new ChunkJobResult.Success<>(output, System.nanoTime() - startTime);
                    RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.EXECUTED, cpuToken, -1);
                    RenderProfiling.add(ProfileCounter.CHUNK_JOBS_COMPLETED, 1);
                    TerrainCapture.event("executed", Map.of());
                } else {
                    TerrainCapture.event(this.task.captureDeferred() ? "deferred" : "cancelled", Map.of());
                    RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.CANCELLED, cpuToken, -1);
                    RenderProfiling.add(ProfileCounter.CHUNK_JOBS_CANCELLED, 1);
                }
            } catch (Throwable throwable) {
                result = new ChunkJobResult.Failure<>(throwable);
                ChunkBuilder.LOGGER.error("Chunk build failed", throwable);
                TerrainCapture.event("failed", Map.of("exception", throwable.getClass().getName(),
                    "message", String.valueOf(throwable.getMessage())));
                RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.FAILED, cpuToken, -1);
                RenderProfiling.add(ProfileCounter.CHUNK_JOBS_FAILED, 1);
            } finally {
                RenderProfiling.endCpu(cpuToken);
            }
        }

        try {
            if (!this.started) {
                TerrainCapture.event("cancelled_before_execution", Map.of());
                RenderProfiling.add(ProfileCounter.CHUNK_JOBS_CANCELLED, 1);
                RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.CANCELLED, 0, -1);
                this.task.releaseUnstartedContext();
            }

            this.consumer.accept(result);
        } catch (Throwable throwable) {
            if (result instanceof ChunkJobResult.Success<OUTPUT> success && success.output() instanceof ChunkTaskOutput output) {
                output.finishProfileTask(TaskEvent.Stage.DISCARDED_ABORTED, 0, -1);
            }
            throw new RuntimeException("Exception while consuming result", throwable);
        }
    }

    @Override
    public boolean isStarted() {
        return this.started;
    }
}
