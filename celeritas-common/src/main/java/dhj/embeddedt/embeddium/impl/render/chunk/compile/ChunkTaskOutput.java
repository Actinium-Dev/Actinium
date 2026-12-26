package dhj.embeddedt.embeddium.impl.render.chunk.compile;

import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.Locale;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import org.apache.logging.log4j.LogManager;

public abstract class ChunkTaskOutput {
    public final RenderSection render;
    public final int buildTime;
    private TaskTrace profileTask;
    private CaptureContext renderCapture = RenderCaptures.context();
    private @Nullable TerrainTask terrainTask;
    private @Nullable TerrainScope lifetime;

    /** Transfer the job's retained state to the native output owner. */
    public final void retainUntilDeleted(TerrainScope lifetime) {
        if (this.lifetime != null) throw new IllegalStateException("Output already has a lifetime");
        this.lifetime = lifetime;
    }

    /** Keep the admission until the render thread publishes or discards this output. */
    public final void attachTerrainTask(TerrainTask terrainTask) {
        if (this.terrainTask != null) throw new IllegalStateException("Output already has a terrain admission");
        this.terrainTask = terrainTask;
    }

    public final @Nullable TerrainTask terrainTask() { return terrainTask; }

    /** Supplies copied build attribution to the mesh installed by this result. */
    public CaptureContext renderCapture() { return renderCapture; }

    /** Transfers submission identity from the executor to the result's render-thread owner. */
    public void attachProfileTask(TaskTrace trace) {
        this.profileTask = trace;
    }

    /** Associates this result with the shared upload batch interval. */
    public void beginProfileUpload(long token) {
        RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.UPLOAD_STARTED, token, -1);
        captureEvent("upload_started", -1);
    }

    /** Emits one terminal result; later resource cleanup leaves completed traces unchanged. */
    public void finishProfileTask(TaskEvent.Stage stage, long token, long bytes) {
        TaskTrace trace = this.profileTask;
        this.profileTask = null;
        RenderProfiling.taskEvent(trace, stage, token, bytes);
        captureEvent(stage.name().toLowerCase(Locale.ROOT), bytes);
        renderCapture = null;
    }

    private void captureEvent(String stage, long bytes) {
        if (renderCapture == null || !RenderCaptures.isActive()) return;
        try (CaptureScope ignored = RenderCaptures.bind(renderCapture)) {
            TerrainCapture.event(stage, Map.of("sectionId", render.captureId(), "buildFrame", buildTime, "bytes", bytes));
        }
    }

    /** Reports whether upload byte accounting is needed for this retained task. */
    public boolean hasProfileTask() { return this.profileTask != null; }

    /** Keeps upload outcomes available when scene capture runs without a CPU profiler. */
    public boolean hasCaptureTask() { return this.renderCapture != null; }

    /** Counts this result's submitted vertex and index bytes, including zero-byte mesh removal. */
    public abstract long uploadBytes();

    protected ChunkTaskOutput(RenderSection render, int buildTime) {
        this.render = render;
        this.buildTime = buildTime;
    }

    public void delete() {
        var scope = lifetime;
        lifetime = null;
        if (scope != null) {
            try {
                scope.close();
            } catch (RuntimeException failure) {
                LogManager.getLogger("Actinium/Terrain").error("Output release callback failed for {}", render, failure);
            }
        }
    }
}
