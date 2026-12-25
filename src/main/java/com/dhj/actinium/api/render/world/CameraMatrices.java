package com.dhj.actinium.api.render.world;

import org.jetbrains.annotations.Nullable;

/**
 * Camera snapshots for temporal reprojection.
 * @param current camera used to draw the candidate frame
 * @param previous camera from the last successful frame, or null when history is unavailable
 */
public record CameraMatrices(Frame current, @Nullable Frame previous) {
    /**
     * OpenGL matrices are returned as independent 16-element column-major arrays.
     * @param stableProjection world projection before applying the addon offset
     * @param actualProjection world projection used to draw the frame
     * @param modelView transformation from render-origin-relative coordinates to view space
     * @param cameraPosition world-space position of the viewer, including the camera offset
     * @param renderOrigin world-space origin used for rendering geometry
     * @param near positive distance to the near clip plane in view space
     * @param far positive distance to the far clip plane in view space
     */
    public record Frame(float[] stableProjection, float[] actualProjection, float[] modelView,
                        Position cameraPosition, Position renderOrigin, float near, float far) {
        public Frame {
            if (stableProjection.length != 16 || actualProjection.length != 16 || modelView.length != 16) {
                throw new IllegalArgumentException("Camera matrices must have 16 elements");
            }
            stableProjection = stableProjection.clone();
            actualProjection = actualProjection.clone();
            modelView = modelView.clone();
        }

        @Override
        public float[] stableProjection() {
            return stableProjection.clone();
        }

        @Override
        public float[] actualProjection() {
            return actualProjection.clone();
        }

        @Override
        public float[] modelView() {
            return modelView.clone();
        }
    }

    /** Double-precision world coordinates, in blocks. */
    public record Position(double x, double y, double z) {
    }
}
