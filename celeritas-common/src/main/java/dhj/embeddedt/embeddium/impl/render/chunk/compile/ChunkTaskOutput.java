package dhj.embeddedt.embeddium.impl.render.chunk.compile;

import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;

public abstract class ChunkTaskOutput {
    public final RenderSection render;
    public final int buildTime;
    private TaskTrace profileTask;

    /** Transfers submission identity from the executor to the result's render-thread owner. */
    public void attachProfileTask(TaskTrace trace) {
        this.profileTask = trace;
    }

    /** Associates this result with the shared upload batch interval. */
    public void beginProfileUpload(long token) {
        RenderProfiling.taskEvent(this.profileTask, TaskEvent.Stage.UPLOAD_STARTED, token, -1);
    }

    /** Emits one terminal result; later resource cleanup leaves completed traces unchanged. */
    public void finishProfileTask(TaskEvent.Stage stage, long token, long bytes) {
        TaskTrace trace = this.profileTask;
        this.profileTask = null;
        RenderProfiling.taskEvent(trace, stage, token, bytes);
    }

    /** Reports whether upload byte accounting is needed for this retained task. */
    public boolean hasProfileTask() { return this.profileTask != null; }

    /** Counts this result's submitted vertex and index bytes, including zero-byte mesh removal. */
    public abstract long uploadBytes();

    protected ChunkTaskOutput(RenderSection render, int buildTime) {
        this.render = render;
        this.buildTime = buildTime;
    }

    public void delete() {

    }
}
