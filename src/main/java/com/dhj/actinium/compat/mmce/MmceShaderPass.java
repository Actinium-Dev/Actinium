package com.dhj.actinium.compat.mmce;

import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import net.coderbot.iris.Iris;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;

/** Selects the pass that owns MMCE's shared controller buffers. */
public final class MmceShaderPass {
    private MmceShaderPass() {}

    public static boolean shouldQueueController() {
        // ShadowRenderer visits the TESR but never flushes MMCE's queue. Its entries would
        // survive into the main view and be submitted alongside a second copy of the model.
        return !InternalShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    public static boolean drawEmissionInline(boolean optifineShaders) {
        // Only change renderWithBuffer's choice of geometry. The native bloom callback
        // still owns controller cleanup, including when it has no emissive geometry left.
        return optifineShaders || (Iris.enabled && IrisApiV0Impl.INSTANCE.isShaderPackInUse());
    }
}
