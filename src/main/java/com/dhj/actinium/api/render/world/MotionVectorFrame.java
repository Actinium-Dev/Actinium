package com.dhj.actinium.api.render.world;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** Read-only RG16F GL_TEXTURE_2D at world input resolution. Vectors point from current to previous
 * unjittered positions in input pixels. Positive X points right and positive Y points up.
 * Dynamic-only inputs require a same-sized red coverage mask. Nonzero selects a valid vector,
 * including a stationary object. Full-frame vectors do not use a mask. */
public record MotionVectorFrame(int texture, RenderSize size, Coverage coverage, @Nullable Integer coverageMaskTexture) {
    /** Describes a full-frame motion texture. */
    public MotionVectorFrame(int texture, RenderSize size, Coverage coverage) {
        this(texture, size, coverage, null);
    }

    public MotionVectorFrame {
        if (texture <= 0) {
            throw new IllegalArgumentException("Motion-vector texture id must be positive");
        }
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(coverage, "coverage");
        if ((coverage == Coverage.DYNAMIC_OBJECTS) != (coverageMaskTexture != null)) {
            throw new IllegalArgumentException("Only dynamic-only vectors require a coverage mask");
        }
        if (coverageMaskTexture != null && (coverageMaskTexture <= 0 || coverageMaskTexture == texture)) {
            throw new IllegalArgumentException("Motion coverage must use a separate valid texture");
        }
    }
}
