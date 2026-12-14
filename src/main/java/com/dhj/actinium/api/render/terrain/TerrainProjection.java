package com.dhj.actinium.api.render.terrain;

import java.util.Arrays;

/**
 * Render-thread hint for camera mods with parallel rays or a perspective-to-orthographic blend.
 * The caller still owns the graphics projection. Actinium uses the hint for main terrain visibility.
 */
public final class TerrainProjection {
    private static TerrainProjection current;
    private final float[] matrix;

    private TerrainProjection(float[] matrix) {
        this.matrix = matrix.clone();
    }

    /**
     * Supply the 16 column-major projection elements before main terrain setup, including during
     * transitions. Pass null when returning to perspective or releasing the camera. The input can
     * be reused immediately. Portal and shadow views keep their own culling rules.
     */
    public static void setOrthographic(float[] matrix) {
        if (matrix == null) {
            current = null;
        } else if (matrix.length != 16) {
            throw new IllegalArgumentException("Expected a 4x4 projection matrix");
        } else if (current == null || !Arrays.equals(current.matrix, matrix)) {
            current = new TerrainProjection(matrix);
        }
    }

    /** Stable identity until the matrix changes, or null for the default perspective camera. */
    public static TerrainProjection current() {
        return current;
    }
}
