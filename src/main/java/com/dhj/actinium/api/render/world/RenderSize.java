package com.dhj.actinium.api.render.world;

/** Dimensions of a render area in pixels. */
public record RenderSize(int width, int height) {
    public RenderSize {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Render dimensions must be positive");
        }
    }
}
