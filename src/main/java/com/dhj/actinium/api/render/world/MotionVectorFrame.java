package com.dhj.actinium.api.render.world;

import java.util.Objects;

/** Read-only RG16F GL_TEXTURE_2D at world input resolution. Vectors point from current to previous
 * unjittered positions in input pixels. Positive X points right and positive Y points up. */
public record MotionVectorFrame(int texture, RenderSize size, Coverage coverage) {
    public MotionVectorFrame {
        if (texture <= 0) {
            throw new IllegalArgumentException("Motion-vector texture id must be positive");
        }
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(coverage, "coverage");
    }
}
