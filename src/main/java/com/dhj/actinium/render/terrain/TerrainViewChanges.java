package com.dhj.actinium.render.terrain;

import org.joml.Vector3fc;

/** Tracks changes to the main frustum that can occur while the view entity stands still. */
final class TerrainViewChanges {
    private static final float DISTANCE_SQUARED_EPSILON = 1.0e-3f;

    private int lastView = -1;
    private float lastProjectionScale;
    private float lastDistanceSquared;

    boolean update(int view, float projectionScale, Vector3fc eyeOffset) {
        float distanceSquared = view == 0 ? 0.0f : eyeOffset.lengthSquared();
        // Keep the last accepted distance so sub-threshold zoom steps accumulate.
        if (view == lastView && projectionScale == lastProjectionScale
                && Math.abs(distanceSquared - lastDistanceSquared) <= DISTANCE_SQUARED_EPSILON) {
            return false;
        }
        lastView = view;
        lastProjectionScale = projectionScale;
        lastDistanceSquared = distanceSquared;
        return true;
    }

    void reset() {
        lastView = -1;
    }
}
