package net.coderbot.iris.pipeline;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Tracks the last submitted search separately from the terrain actually drawn. */
final class ShadowSearchTracker {
    private static final long MAX_SNAPSHOT_AGE_NANOS = 250_000_000L;
    private final Vector3d snapshotOrigin = new Vector3d();
    private final Matrix4f snapshotProjection = new Matrix4f();
    private long snapshotNanos;
    private boolean searchPending;
    private float searchedShadowAngle = Float.NaN;

    /** The threshold is relative to the last submitted search, including camera and chunk updates. */
    boolean needsAngleUpdate(float currentAngle, float sinElevation, int angleMilliDegrees, int horizonPercent) {
        if (angleMilliDegrees == 0 || Float.isNaN(searchedShadowAngle)) {
            return true;
        }

        float rotation = currentAngle - searchedShadowAngle;
        float distance = Math.abs(rotation - Math.round(rotation));
        float scale = Math.max(horizonPercent / 100.0f, sinElevation * sinElevation);
        return distance > angleMilliDegrees / 360_000.0f * scale;
    }

    /** Camera movement and chunk uploads can submit a search inside terrain setup. */
    void recordSubmissions(int submissionsBefore, int submissionsAfter, float shadowAngle) {
        if (submissionsAfter <= submissionsBefore) {
            return;
        }

        this.searchPending = true;
        this.searchedShadowAngle = shadowAngle;
    }

    /** Synchronous searches publish before drawing, while async results arrive at the next frame's join. */
    float angleForFrame(float currentShadowAngle, boolean asynchronous) {
        float angle = asynchronous && searchPending ? searchedShadowAngle : currentShadowAngle;
        this.searchPending = false;
        return angle;
    }

    void recordSnapshot(long frameNanos, Vector3dc camera, float interval, Matrix4fc projection) {
        snapshotNanos = frameNanos;
        snapshotProjection.set(projection);
        snapshotOrigin.set(gridOrigin(camera.x(), interval), gridOrigin(camera.y(), interval), gridOrigin(camera.z(), interval));
    }

    /** Check before angleForFrame consumes the pending search. */
    boolean canReuseSnapshot(long frameNanos, boolean asynchronous, Vector3dc camera, float interval, Matrix4fc projection) {
        return !(asynchronous && searchPending)
            && frameNanos - snapshotNanos < MAX_SNAPSHOT_AGE_NANOS
            && snapshotProjection.equals(projection)
            && snapshotOrigin.equals(gridOrigin(camera.x(), interval), gridOrigin(camera.y(), interval), gridOrigin(camera.z(), interval));
    }

    private static double gridOrigin(double position, float interval) {
        if (interval == 0.0F) return position;
        // Match the signed remainder in ShadowMatrices.snapModelViewToGrid, including negative cells.
        float coordinate = (float) position;
        return coordinate - coordinate % interval;
    }
}
