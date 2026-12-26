package com.dhj.actinium.api.render.upscaling;

import com.dhj.actinium.api.render.world.ColorSpace;

import java.util.Set;

/** Describes an algorithm and creates its render-thread session. */
public interface WorldRenderProvider {
    /** Returns the capabilities required for this activation. Called on the render thread. */
    Set<RenderCapability> requirements();

    /**
     * Allows a temporal session to run after the shader pack's own temporal AA filter.
     * Called on the render thread when a known temporal AA option is enabled.
     * Reported jitter includes additional offsets declared by the shader pack.
     */
    default boolean toleratesShaderPackTemporalAA() {
        return false;
    }

    /**
     * Allows a cooperating pack to run final shading on the reconstructed scene. Both scene textures
     * use this internal format and transfer function. The default processes the finished world instead.
     */
    default boolean acceptsShaderScene(int internalFormat, ColorSpace colorSpace) {
        return false;
    }

    /**
     * Creates a session after the render thread validates all required capabilities. Comparison captures
     * open a second session while the display session is live. Keep mutable resources and history separate
     * so closing the comparison session does not interrupt the display.
     */
    UpscalingSession open();
}
