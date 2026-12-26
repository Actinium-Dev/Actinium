package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.compat.thaumicaugmentation.ThaumicShaderTiles;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import com.gtnewhorizons.angelica.rendering.particles.ParticleInstancer;

public final class TesrLifecycle {

    private TesrLifecycle() {}

    /** Abandon unsubmitted work without destroying reusable geometry or atlas pages. */
    public static void abortFrame(Throwable failure) {
        BatchStateGuard.suspend();
        try {
            ThaumicShaderTiles.discardPending();
            PendingTesrDraws.discardPass();
            ImmediateDrawOrder.endPass();
            TranslucentPeel.endPass();
            try {
                BatchEligibility.reset();
                ModelPartBatcher.INSTANCE.discardInterruptedPass();
            } catch (Throwable cleanup) {
                RenderFailures.suppress(failure, cleanup);
            }
            try {
                TesrBatchRenderer.INSTANCE.discardDeferred();
            } catch (Throwable cleanup) {
                RenderFailures.suppress(failure, cleanup);
            }
        } catch (Throwable cleanup) {
            RenderFailures.suppress(failure, cleanup);
        } finally {
            BatchStateGuard.resume();
        }
    }

    public static void reset() {
        ThaumicShaderTiles.discardPending();
        ImmediateDrawOrder.endPass();
        ShadowFastTesr.clear();
        ShadowTesrDraws.clear();
        TranslucentPeel.destroy();
        TesrBatchRenderer.INSTANCE.clearRetained();
        ModelPartBatcher.INSTANCE.clear();
        EntityTextureAtlas.INSTANCE.freePages();
        // Rejection bookkeeping outlives the flag that gates the feature, so release it here too.
        EntityShadowReplay.clear();
        TesrLightCache.clear();
        BeaconBeamMeshes.clear();
        BatchEligibility.reset();
        ParticleInstancer.clear();

        RenderLayer.clearInterningAndHooks();
        DrawState.clearInterning();
    }
}
