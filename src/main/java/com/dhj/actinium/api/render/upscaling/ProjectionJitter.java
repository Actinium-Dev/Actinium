package com.dhj.actinium.api.render.upscaling;

/** Projection offset in input pixels, positive to the right and up. */
public record ProjectionJitter(float x, float y) {
    public static final ProjectionJitter ZERO = new ProjectionJitter(0, 0);

    public ProjectionJitter {
        if (!Float.isFinite(x) || !Float.isFinite(y)) {
            throw new IllegalArgumentException("Projection jitter must be finite");
        }
    }
}
