package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import java.util.Map;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/** Uncaptured state changes draw the queued batch before the mutation takes effect. */
final class BatchStateFallback {
    private static final Runnable FLUSH = BatchStateFallback::flush;

    static void install() {
        BatchStateGuard.flush = FLUSH;
        // Shader-side code asks the guard instead of the host class whether draws are batched, which
        // is what defers a program selection out of an active batch.
        BatchStateGuard.batchingAllowed = BatchEligibility::batchingAllowed;
    }

    static void flush() {
        final ModelPartBatcher models = ModelPartBatcher.INSTANCE;
        final TesrBatchRenderer tesrs = TesrBatchRenderer.INSTANCE;
        if (!models.isActive() && !tesrs.hasPendingGeometry()) return;
        // Pass setup may establish defaults after beginPass, before any renderer or queued draw.
        if (!models.hasQueuedGeometry() && !tesrs.hasQueuedGeometry() && !BatchEligibility.insideRenderer()) return;
        RenderCaptures.event(CaptureEvidence.STATE, "batch_state_flush", () -> Map.of(
            "insideRenderer", BatchEligibility.insideRenderer(),
            "modelGeometry", models.hasQueuedGeometry(),
            "tesrGeometry", tesrs.hasQueuedGeometry()), CaptureStackSite.CHANGE);
        final int mode = GLSMMatrices.getMatrixMode().getMode();
        final int unit = GLSMTextures.getActiveTextureUnit();
        BatchEligibility.onUncapturedState();
        final long before = GLSMDraws.drawCalls;
        try {
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            if (models.hasQueuedGeometry() || tesrs.hasQueuedGeometry()) TranslucentPeel.flush();
            models.flushForStateChange();
            tesrs.flushForStateChange();
        } finally {
            GLSMMatrices.glMatrixMode(mode);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            BatchEligibility.onBatchFlushed(GLSMDraws.drawCalls - before);
        }
    }

}
