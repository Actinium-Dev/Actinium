package com.dhj.actinium.shadows;

import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import net.irisshaders.iris.api.v0.IrisApi;

public final class ShadowRenderingState {
    private ShadowRenderingState() {
    }

    public static boolean areShadowsCurrentlyBeingRendered() {
        return InternalShadowRenderingState.areShadowsCurrentlyBeingRendered()
            || IrisApi.getInstance().isRenderingShadowPass();
    }
}
