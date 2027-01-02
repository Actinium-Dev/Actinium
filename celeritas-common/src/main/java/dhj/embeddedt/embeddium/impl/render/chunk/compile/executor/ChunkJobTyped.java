package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainJob;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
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
    private final @Nullable TerrainJob terrainJob;
    private @Nullable Throwable claimFailure;

    private volatile boolean cancelled;
    private volatile boolean started;
    private volatile boolean delivered;
    private final long submittedFrame = RenderFrames.current();
    private final ProfilePoint profilePoint;
    private final TaskTrace profileTask;
    private final CaptureContext renderCapture;

    // Ordering keys are assigned once before the queue publishes this job.
    long priority;
    long sequence;
    @Nullable ChunkJobTyped<?, ?> nextSubmission;
    /** A blocking finish can share the important priority with builds and sorts. */
    final boolean deferredFinish;
    /** A concurrent ranker can still hold a snapshot of a job another thread already removed. */
    volatile boolean claimed;
    /** Published ownership includes jobs waiting for the worker to accept their submission. */
    volatile @Nullable TerrainClaimIndex queuedIn;
    boolean indexed;
    /** The optional blocking collector's registration is guarded by the queue lock. */
    @Nullable TerrainClaimIndex submittedTo;
    int submittedPosition;

    ChunkJobTyped(TASK task, Consumer<@Nullable ChunkJobResult<OUTPUT>> consumer) {
        this.task = task;
        this.consumer = consumer;
        this.profilePoint = task instanceof ChunkBuilderSortTask ? ProfilePoint.CHUNK_SORT : ProfilePoint.CHUNK_BUILD;
        this.profileTask = RenderProfiling.submitTask(this.profilePoint, this.submittedFrame);
        this.renderCapture = TerrainCapture.submit(task, task instanceof ChunkBuilderSortTask ? "sort" : "build");
        var admission = task.terrainTask();
        try {
            var phase = admission == null ? null : task.terrainPhase();
            this.deferredFinish = phase == TerrainWork.Phase.FINISH;
            this.terrainJob = admission == null ? null : admission.pipeline().job(admission.work(), phase);
        } catch (RuntimeException | Error failure) {
            RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.FAILED, 0, -1);
            throw failure;
        }
        RenderProfiling.add(ProfileCounter.CHUNK_JOBS_SUBMITTED, 1);
    }

    @Nullable
    public TerrainTask terrainTask() {
        return this.task.terrainTask();
    }

    void notifyQueued() {
        var admission = task.terrainTask();
        if (admission != null) admission.work().queued(task.terrainPhase());
    }

    void notifyClaimed() {
        var admission = task.terrainTask();
        if (admission != null) admission.work().claimed(task.terrainPhase());
    }

    boolean delivered() {
        return this.delivered;
    }

    @Override
    public boolean isCancelled() {
        return this.cancelled;
    }

    @Override
    public void setCancelled() {
        this.cancelled = true;
        var admission = task.terrainTask();
        if (admission != null) admission.signalCaptureCancellation();
        var index = queuedIn;
        if (index != null) index.cancelled(this);
    }

    /** A claimed job still owns its snapshot and a completion permit when a policy callback fails. */
    void rejectClaim(Throwable failure) {
        this.claimFailure = failure;
        this.cancelled = true;
    }

    @Override
    public void execute(ChunkBuildContext context) {
        try (CaptureScope ignored = RenderCaptures.bind(renderCapture)) {
            executeCaptured(context);
        } finally {
            this.delivered = true;
        }
    }

    private void executeCaptured(ChunkBuildContext context) {
        ChunkJobResult<OUTPUT> result = null;
        TerrainTask admission = this.task.terrainTask();

        if (!this.cancelled) {
            this.started = true;

            long startTime = System.nanoTime();
            long cpuToken = RenderProfiling.beginCpu(this.profilePoint, this.submittedFrame,
                this.profileTask == null ? -1 : startTime - this.profileTask.submittedNanos(),
                this.profileTask == null ? 0 : this.profileTask.id());
            RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.EXECUTION_STARTED, cpuToken, -1);

            try {
                TerrainCapture.event("execution_started", Map.of());
                var output = admission == null ? this.task.execute(context, this) : executeTerrain(context, admission);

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
                if (admission != null && result instanceof ChunkJobResult.Success<OUTPUT> success
                    && success.output() instanceof ChunkTaskOutput mesh) discard(mesh, throwable);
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
                try {
                    this.task.releaseUnstartedContext();
                    if (claimFailure != null) result = new ChunkJobResult.Failure<>(claimFailure);
                } catch (RuntimeException | Error failure) {
                    if (admission == null) throw failure;
                    if (claimFailure != null && claimFailure != failure) failure.addSuppressed(claimFailure);
                    result = new ChunkJobResult.Failure<>(failure);
                }
            }

            if (this.terrainJob != null) {
                var output = result instanceof ChunkJobResult.Success<OUTPUT> success
                    && success.output() instanceof ChunkTaskOutput mesh ? mesh : null;
                try {
                    var scope = this.terrainJob.delivered(output);
                    if (scope != null) {
                        if (output == null) scope.close();
                        else output.retainUntilDeleted(scope);
                    }
                } catch (RuntimeException | Error failure) {
                    ChunkBuilder.LOGGER.error("Terrain job delivery callback failed", failure);
                    if (output != null) discard(output, failure);
                    if (result instanceof ChunkJobResult.Failure<OUTPUT> failed) {
                        if (failed.throwable() != failure) failed.throwable().addSuppressed(failure);
                    } else {
                        result = new ChunkJobResult.Failure<>(failure);
                    }
                }
            }
            if (admission != null && !this.deferredFinish) {
                if (result == null && this.task.captureDeferred()) {
                    try {
                        this.task.publishTerrainHandoff();
                    } catch (RuntimeException | Error failure) {
                        result = new ChunkJobResult.Failure<>(failure);
                    }
                }
                if (result instanceof ChunkJobResult.Failure<OUTPUT> failed) {
                    try {
                        this.task.abortTerrainHandoff(failed.throwable());
                    } catch (RuntimeException | Error cleanup) {
                        if (cleanup != failed.throwable()) failed.throwable().addSuppressed(cleanup);
                    }
                    admission.abandon(failed.throwable());
                    result = null;
                } else if (result == null && !this.task.captureDeferred()) {
                    admission.abandon(null);
                }
            }
            this.consumer.accept(result);
        } catch (Throwable throwable) {
            if (result instanceof ChunkJobResult.Success<OUTPUT> success && success.output() instanceof ChunkTaskOutput output) {
                if (admission != null) {
                    discard(output, throwable);
                    admission.abandon(throwable);
                } else {
                    output.finishProfileTask(TaskEvent.Stage.DISCARDED_ABORTED, 0, -1);
                }
            }
            throw new RuntimeException("Exception while consuming result", throwable);
        }
    }

    /** A job rejected by the queue never reaches the ordinary delivery path. */
    void rejected() {
        try {
            if (this.terrainJob != null) {
                var scope = this.terrainJob.delivered(null);
                if (scope != null) scope.close();
            }
        } finally {
            RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.CANCELLED, 0, -1);
            RenderProfiling.add(ProfileCounter.CHUNK_JOBS_CANCELLED, 1);
        }
    }

    private static void discard(ChunkTaskOutput output, Throwable cause) {
        try {
            try {
                output.finishProfileTask(TaskEvent.Stage.DISCARDED_ABORTED, 0, -1);
            } finally {
                output.delete();
            }
        } catch (RuntimeException | Error cleanup) {
            if (cleanup != cause) cause.addSuppressed(cleanup);
        }
    }

    private OUTPUT executeTerrain(ChunkBuildContext context, TerrainTask admission) {
        OUTPUT output = null;
        boolean entered = false;
        try {
            if (this.cancelled || !admission.valid()) return null;
            try (TerrainScope ignored = admission.work().enter(this.task.terrainPhase())) {
                entered = true;
                output = this.task.execute(context, this);
                if (output instanceof ChunkTaskOutput mesh) mesh.attachTerrainTask(admission);
            }
            return output;
        } catch (RuntimeException | Error failure) {
            if (output instanceof ChunkTaskOutput mesh) discard(mesh, failure);
            throw failure;
        } finally {
            if (!entered) this.task.releaseUnstartedContext();
        }
    }

    @Override
    public boolean isStarted() {
        return this.started;
    }
}
