package com.dhj.actinium.api.render.world;

import java.util.Objects;

/**
 * Inputs available when planning a world frame.
 *
 * @param output native output size
 * @param timing timing of the candidate frame
 * @param shaderPackTemporalAADetected whether a known shader pack temporal AA option is enabled.
 *                                     Custom or hardcoded filters may go undetected.
 */
public record WorldRenderContext(RenderSize output, FrameTiming timing, boolean shaderPackTemporalAADetected) {
    /** Creates a context without shader pack detection data. */
    public WorldRenderContext(RenderSize output, FrameTiming timing) {
        this(output, timing, false);
    }

    public WorldRenderContext {
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(timing, "timing");
    }
}
