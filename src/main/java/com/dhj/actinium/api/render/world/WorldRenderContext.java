package com.dhj.actinium.api.render.world;

import java.util.Objects;

/** Native output size and timing available before world drawing. */
public record WorldRenderContext(RenderSize output, FrameTiming timing) {
    public WorldRenderContext {
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(timing, "timing");
    }
}
