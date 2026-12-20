package com.dhj.actinium.render.iris;

import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLifecycle;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import org.lwjgl.opengl.GL11;

/** Only the owner of the outer world view can abandon its shared render state. */
public final class WorldRenderRecovery {
    private WorldRenderRecovery() {}

    public static void abort(Throwable failure) {
        BatchStateGuard.suspend();
        try {
            try {
                TesrLifecycle.abortFrame(failure);
            } catch (Throwable cleanup) {
                RenderFailures.suppress(failure, cleanup);
            }
            try {
                WorldRenderingPipeline pipeline = Iris.enabled ? Iris.getPipelineManager().getPipelineNullable() : null;
                if (pipeline != null) pipeline.abortLevelRendering();
                else GbufferPrograms.abortFrame();
            } catch (Throwable cleanup) {
                RenderFailures.suppress(failure, cleanup);
            }
        } finally {
            BatchStateGuard.resume();
        }
    }

    public static void restoreFill(Throwable failure) {
        if (failure != null) BatchStateGuard.suspend();
        try {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
        } catch (Throwable cleanup) {
            if (failure == null) throw cleanup;
            RenderFailures.suppress(failure, cleanup);
        } finally {
            if (failure != null) BatchStateGuard.resume();
        }
    }
}
