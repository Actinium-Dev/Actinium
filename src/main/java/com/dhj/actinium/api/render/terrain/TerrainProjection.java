package com.dhj.actinium.api.render.terrain;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;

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

    /**
     * Returns the signed near depth for a low camera looking down at a ground plane. Supply the
     * vertical extent below the eye at depth zero, its growth per block of depth, the downward
     * component of the unit view direction, ground clearance and the available terrain radius.
     * The caller uses the returned depth for both projection and visibility queries.
     */
    public static double groundNearPlane(double near, double extent, double growth, double downward,
                                          double clearance, double radius) {
        if (!(downward > 0 && extent > 0 && growth >= 0 && clearance > 0 && radius > 0)) return near;
        // The lowest ray meets the ground when clearance - extent = depth * (downward + growth).
        // Keep a small margin for floating point depth interpolation and stay inside the loaded world.
        double depth = (clearance * 0.98 - extent) / (downward + growth);
        return Math.max(-radius, Math.min(near, depth));
    }

    /** Stable identity until the matrix changes, or null for the default perspective camera. */
    public static TerrainProjection current() {
        return current;
    }

    /** Restore the same projection identity after a nested camera changes its hint. */
    public static TerrainScope save() {
        var saved = current;
        return () -> current = saved;
    }
}
