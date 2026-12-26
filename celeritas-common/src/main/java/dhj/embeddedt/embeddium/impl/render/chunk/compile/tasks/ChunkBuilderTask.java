package dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import org.jetbrains.annotations.Nullable;

import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;

/**
 * Build tasks are immutable jobs (with optional prioritization) which contain all the necessary state to perform
 * chunk mesh updates or quad sorting off the main thread.
 *
 * When a task is constructed on the main thread, it should copy all the state it requires in order to complete the task
 * without further synchronization. The task will then be scheduled for async execution on a thread pool.
 *
 * After the task completes, it returns a "build result" which contains any computed data that needs to be handled
 * on the main thread.
 */
public abstract class ChunkBuilderTask<OUTPUT> {
    private @Nullable TerrainTask terrainTask;

    /** Keep the admission attached to the task even when execution changes threads. */
    public final void attachTerrainTask(TerrainTask terrainTask) {
        if (this.terrainTask != null) throw new IllegalStateException("Task already has a terrain admission");
        this.terrainTask = terrainTask;
    }

    public final @Nullable TerrainTask terrainTask() { return this.terrainTask; }

    /** Deferred finishers override this to bind the original build's client state. */
    public TerrainWork.Phase terrainPhase() { return TerrainWork.Phase.BUILD; }

    /** A capture may begin as soon as the build scope has released its thread-local state. */
    public void publishTerrainHandoff() {
    }

    /** Release a handoff that could not be published because the scope failed to close. */
    public void abortTerrainHandoff(Throwable failure) {
    }

    /** Identifies section work while allowing non-section executor jobs to use their enclosing subject. */
    public RenderSection captureSection() { return null; }

    /** Copies submission attribution; deferred work overrides this with its original build context. */
    public CaptureContext captureParent() { return RenderCaptures.context(); }

    /** Distinguishes a render-thread handoff from a cancelled task returning no output. */
    public boolean captureDeferred() { return false; }

    /**
     * Executes the given build task asynchronously from the calling thread. The implementation should be careful not
     * to access or modify global mutable state.
     *
     * @return null if the task was cancelled
     */
    public abstract OUTPUT execute(ChunkBuildContext context, CancellationToken cancellationToken);

    /**
     * Releases the state this task acquired on the render thread before it was queued, for a job the executor
     * cancelled before it could start. Such a job never reaches {@link #execute(ChunkBuildContext, CancellationToken)},
     * so the task still owns that state: a chunk build holds the section snapshot of its
     * {@code ChunkRenderContext} until the slice copies it.
     *
     * <p>Called exactly once by the job executor, right before it delivers the cancelled result. A task that did start
     * owns its state through {@link #execute(ChunkBuildContext, CancellationToken)}, including the paths where it
     * reports a cancellation itself, so the default implementation releases nothing.</p>
     */
    public void releaseUnstartedContext() {
    }
}
