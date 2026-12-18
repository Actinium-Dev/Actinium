package com.dhj.actinium.api.render.upscaling;

import java.util.Set;

/** Describes an algorithm and creates its render-thread session. */
public interface WorldRenderProvider {
    /** Returns the capabilities required for this activation. Called on the render thread. */
    Set<RenderCapability> requirements();

    /** Creates a session after the render thread validates all required capabilities. */
    UpscalingSession open();
}
