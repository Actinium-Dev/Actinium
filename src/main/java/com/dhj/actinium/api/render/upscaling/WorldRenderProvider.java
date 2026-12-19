package com.dhj.actinium.api.render.upscaling;

import java.util.Set;

/** Describes an algorithm and creates its render-thread session. */
public interface WorldRenderProvider {
    /** Returns the capabilities required for this activation. Called on the render thread. */
    Set<RenderCapability> requirements();

    /**
     * Allows a temporal session to run after the shader pack's own temporal AA filter.
     * Called on the render thread when a known temporal AA option is enabled.
     * The provider chooses its jitter strategy. Offsets applied inside shader programs
     * are invisible to Actinium and are excluded from the reported projection jitter.
     */
    default boolean toleratesShaderPackTemporalAA() {
        return false;
    }

    /** Creates a session after the render thread validates all required capabilities. */
    UpscalingSession open();
}
