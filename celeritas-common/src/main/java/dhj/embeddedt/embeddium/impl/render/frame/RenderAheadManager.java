package dhj.embeddedt.embeddium.impl.render.frame;

import com.mitchej123.lwjgl.GL32;
import com.mitchej123.lwjgl.LWJGLService;
import com.mitchej123.lwjgl.LWJGLServiceProvider;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import org.apache.logging.log4j.LogManager;

/** Render-thread pacing markers. Buffer reuse is synchronized separately by the streaming allocators. */
public class RenderAheadManager {
    // A swap without backpressure can otherwise accumulate seconds of shader work before the next readback.
    private static final int SHADER_RENDER_AHEAD = 2;
    private static final long WAIT_NANOS = 50_000_000L;

    private final LongArrayFIFOQueue fences = new LongArrayFIFOQueue();
    private final Runnable waitForOldest = this::awaitOldest;
    private LWJGLService gl;
    private int limit;
    private boolean failed;

    public RenderAheadManager() {
        // Minecraft is constructed before LWJGL can query the current context.
    }

    RenderAheadManager(LWJGLService gl) {
        this.gl = gl;
    }

    /** Record the first and subsequent frames using the mode sampled immediately before presentation. */
    public void endFrame(int configuredLimit, boolean shaderWorld) {
        final int previousLimit = limit;
        limit = configuredLimit > 0 ? configuredLimit : shaderWorld ? SHADER_RENDER_AHEAD : 0;
        if (limit == 0) {
            clear();
            return;
        }
        // Skip a marker after an unfinished wait. A newly lowered limit still needs this frame's fence.
        if (failed || fences.size() > previousLimit) return;
        if (gl == null) gl = LWJGLServiceProvider.LWJGL;

        long fence = gl.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        if (fence == 0) {
            disable("glFenceSync", 0);
            return;
        }
        fences.enqueue(fence);
    }

    /** The pacer runs this callback once after the swap, before starting the next CPU sample. */
    public Runnable pendingWait() {
        return fences.size() > limit ? waitForOldest : null;
    }

    private void awaitOldest() {
        if (fences.size() <= limit) return;
        // After a limit reduction the newest excess marker covers every older one in this context.
        while (fences.size() - 1 > limit) gl.glDeleteSync(fences.dequeueLong());
        int status = gl.glClientWaitSync(fences.firstLong(), GL32.GL_SYNC_FLUSH_COMMANDS_BIT, WAIT_NANOS);
        if (status == GL32.GL_TIMEOUT_EXPIRED) return;
        if (status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) {
            disable("glClientWaitSync", status);
            return;
        }
        gl.glDeleteSync(fences.dequeueLong());
    }

    private void disable(String operation, int status) {
        LogManager.getLogger("Actinium").warn("{} failed (0x{}), suspending render-ahead pacing", operation,
                Integer.toHexString(status));
        clear();
        failed = true;
    }

    /** Release only our own sync objects while the rendering context is still current. */
    public void clear() {
        limit = 0;
        failed = false;
        while (!fences.isEmpty()) gl.glDeleteSync(fences.dequeueLong());
    }
}
