package com.dhj.actinium.api.render.world;

import org.jetbrains.annotations.Nullable;

/**
 * Tracked first-person transforms for temporal reprojection.
 * @param current transforms captured for the candidate frame
 * @param previous transforms from the last successful frame, or null when history is unavailable
 */
public record HandMatrices(Frame current, @Nullable Frame previous) {
    /**
     * A null slot means its transform is unavailable. The geometry may be absent or drawn outside
     * the tracked path, for example by a Forge hand event listener.
     * @param mainHand held item in the player's main hand
     * @param offHand held item in the player's off hand
     * @param bareArm model of the arm on the player's primary side
     * @param offArm model of the opposite arm, which can be drawn when holding a map with both hands
     */
    public record Frame(@Nullable Transform mainHand, @Nullable Transform offHand,
                        @Nullable Transform bareArm, @Nullable Transform offArm) {
    }

    /**
     * OpenGL matrices are returned as independent 16-element column-major arrays.
     * @param stableProjection hand projection before applying the addon offset
     * @param actualProjection hand projection used to draw the geometry
     * @param modelView first-person pose before item-model or arm-bone transforms
     * @param depthScale factor applied to NDC depth by the hand projection
     */
    public record Transform(float[] stableProjection, float[] actualProjection, float[] modelView, float depthScale) {
        public Transform {
            if (stableProjection.length != 16 || actualProjection.length != 16 || modelView.length != 16) {
                throw new IllegalArgumentException("Hand matrices must have 16 elements");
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
}
