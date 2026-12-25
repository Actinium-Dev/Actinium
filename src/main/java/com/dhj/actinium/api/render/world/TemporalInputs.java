package com.dhj.actinium.api.render.world;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** Read-only GL_TEXTURE_2D inputs borrowed until world presentation returns.
 * Exposure is a 1x1 linear multiplier. Masks use the red channel in [0,1] at source resolution.
 * Null means unavailable. Color space describes the world color supplied to the upscaler. */
public record TemporalInputs(@Nullable MotionVectorFrame motionVectors, ColorSpace colorSpace,
                             @Nullable Integer exposureTexture, @Nullable Integer reactiveMaskTexture,
                             @Nullable Integer transparencyMaskTexture) {
    /** Reusable input value for frames without an external temporal data source. */
    public static final TemporalInputs EMPTY = new TemporalInputs(null, ColorSpace.UNKNOWN, null, null, null);

    public TemporalInputs {
        Objects.requireNonNull(colorSpace, "colorSpace");
        validateTexture(exposureTexture, "exposureTexture");
        validateTexture(reactiveMaskTexture, "reactiveMaskTexture");
        validateTexture(transparencyMaskTexture, "transparencyMaskTexture");
    }

    /** Returns these inputs with the supplied motion vectors while preserving every other field. */
    public TemporalInputs withMotionVectors(MotionVectorFrame motion) {
        Objects.requireNonNull(motion, "motion");
        return motionVectors == motion ? this
            : new TemporalInputs(motion, colorSpace, exposureTexture, reactiveMaskTexture, transparencyMaskTexture);
    }

    /** Replaces the two input-sized masks without changing exposure or motion. */
    public TemporalInputs withMasks(@Nullable Integer reactive, @Nullable Integer transparency) {
        if (Objects.equals(reactive, reactiveMaskTexture) && Objects.equals(transparency, transparencyMaskTexture)) {
            return this;
        }
        return new TemporalInputs(motionVectors, colorSpace, exposureTexture, reactive, transparency);
    }

    private static void validateTexture(@Nullable Integer texture, String name) {
        if (texture != null && texture <= 0) {
            throw new IllegalArgumentException(name + " texture id must be positive");
        }
    }
}
