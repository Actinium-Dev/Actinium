package com.dhj.actinium.render.iris;

import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLifecycle;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import org.lwjgl.opengl.GL11;

/** Only the owner of the outer world view can abandon its shared render state. */
public final class WorldRenderRecovery {
    private WorldRenderRecovery() {}

    /** Releases an interrupted auxiliary view's shared batch before the display view starts. */
    public static void withTessellatorRecovery(Runnable draw) {
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        BufferBuilderExtension batch = (BufferBuilderExtension) buffer;
        boolean wasDrawing = batch.actinium$isDrawing();
        try {
            draw.run();
        } catch (Throwable failure) {
            if (!wasDrawing) {
                try {
                    buffer.setTranslation(0, 0, 0);
                    if (batch.actinium$isDrawing()) batch.actinium$discard();
                } catch (Throwable cleanup) {
                    RenderFailures.suppress(failure, cleanup);
                }
            }
            throw failure;
        }
    }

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

    public static int modelViewDepth() {
        return GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix());
    }

    /** Vanilla pushes before updateCameraAndRender and skips its pop if the frame throws. */
    public static void restoreFrameModelView(int entryDepth, Throwable failure) {
        BatchStateGuard.suspend();
        try {
            int extra = modelViewDepth() - entryDepth;
            if (extra <= 0) return;
            int mode = GLSMMatrices.getMatrixMode().getMode();
            try {
                GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
                for (int i = 0; i < extra; i++) GLSMMatrices.glPopMatrix();
            } finally {
                GLSMMatrices.glMatrixMode(mode);
            }
        } catch (Throwable cleanup) {
            RenderFailures.suppress(failure, cleanup);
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
