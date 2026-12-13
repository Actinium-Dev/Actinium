package net.coderbot.iris.pipeline;

/** Tracks the light angle used to build the latest shadow terrain lists. */
final class ShadowSearchTracker {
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

    /**
     * Records the terrain searches the shadow pass submitted, using the submission counter sampled around the
     * renderer call that submits them.
     *
     * @param submissionsBefore counter value sampled before the call
     * @param submissionsAfter  counter value sampled after the call; only an increase means a search was submitted
     * @param shadowAngle       shadow angle the submitted search built its frustum from
     */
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
}
