package net.coderbot.iris.pipeline;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowSearchTrackerTest {
    @Test
    void measuresDriftFromTheLastActualSearchAcrossFrames() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();
        assertTrue(tracker.needsAngleUpdate(0.25f, 1, 30, 50));
        tracker.recordSubmissions(0, 1, 0.25f);
        tracker.angleForFrame(0.25004f, true);
        assertFalse(tracker.needsAngleUpdate(0.25004f, 1, 30, 50));
        tracker.recordSubmissions(1, 1, 0.25004f);
        assertTrue(tracker.needsAngleUpdate(0.2501f, 1, 30, 50));

        tracker.recordSubmissions(1, 2, 0.2501f);
        assertFalse(tracker.needsAngleUpdate(0.25011f, 1, 30, 50));
        assertTrue(tracker.needsAngleUpdate(0.2501f, 1, 0, 50));
    }

    @Test
    void tightensAtLowElevationWithoutDroppingBelowTheConfiguredFloor() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();
        tracker.recordSubmissions(0, 1, 0.125f);
        float next = 0.12506f;
        assertFalse(tracker.needsAngleUpdate(next, 1, 30, 50));
        assertTrue(tracker.needsAngleUpdate(next, 0.8f, 30, 50));
        assertTrue(tracker.needsAngleUpdate(next, -0.8f, 30, 50));
        assertFalse(tracker.needsAngleUpdate(0.12503f, 0, 30, 50));
        assertFalse(tracker.needsAngleUpdate(next, 0, 30, 100));
    }

    @Test
    void distinguishesRotationWrapFromASunMoonSwitch() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();
        tracker.recordSubmissions(0, 1, 0.99998f);
        assertFalse(tracker.needsAngleUpdate(0.00001f, 0, 30, 50));
        assertTrue(tracker.needsAngleUpdate(0.49998f, 0, 30, 50));
    }

    @Test
    void unchangedSubmissionCountLeavesNoSearchToConsume() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();

        tracker.recordSubmissions(7, 7, 0.42f);

        assertEquals(0.75f, tracker.angleForFrame(0.75f, true));
    }

    @Test
    void synchronousRenderingUsesCurrentLightAndKeepsTheSearchBaseline() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();
        tracker.recordSubmissions(4, 5, 0.25f);
        assertEquals(0.25001f, tracker.angleForFrame(0.25001f, false));
        assertFalse(tracker.needsAngleUpdate(0.25001f, 1, 30, 50));
        assertEquals(0.26f, tracker.angleForFrame(0.26f, true));
    }

    @Test
    void submittedSearchIsConsumedOnceAtTheAngleItWasSearchedWith() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();

        tracker.recordSubmissions(7, 8, 0.42f);

        assertEquals(0.42f, tracker.angleForFrame(0.75f, true));
        assertEquals(0.75f, tracker.angleForFrame(0.75f, true));
    }

    @Test
    void asyncPublicationInvalidatesThePreviousTerrainButSyncResultsWereAlreadyDrawn() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();
        Vector3d camera = new Vector3d(-4.5, 120, 15);
        Matrix4f projection = new Matrix4f();
        tracker.recordSubmissions(7, 8, 0.42f);
        tracker.recordSnapshot(0, camera, 4, projection);
        assertTrue(tracker.canReuseSnapshot(1, false, camera, 4, projection));
        assertFalse(tracker.canReuseSnapshot(1, true, camera, 4, projection));
        assertEquals(0.42f, tracker.angleForFrame(0.43f, true));
        tracker.recordSnapshot(1, camera, 4, projection);
        assertTrue(tracker.canReuseSnapshot(2, true, camera, 4, projection));
    }

    @Test
    void snapshotRequiresTheSameShadowGridAndProjectionAndExpiresWithoutCameraMotion() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();
        Vector3d camera = new Vector3d(-4.5, 120, 15);
        Matrix4f projection = new Matrix4f();
        tracker.recordSnapshot(0, camera, 4, projection);
        camera.x = -7.5;
        assertTrue(tracker.canReuseSnapshot(16_000_000, true, camera, 4, projection));
        assertFalse(tracker.canReuseSnapshot(300_000_000, true, camera, 4, projection));
        camera.x = -8.5;
        assertFalse(tracker.canReuseSnapshot(16_000_000, true, camera, 4, projection));
        tracker.recordSnapshot(0, camera, 0, projection);
        camera.z += 0.25;
        assertFalse(tracker.canReuseSnapshot(16_000_000, true, camera, 0, projection));
        tracker.recordSnapshot(0, camera, 0, projection);
        projection.scale(0.5f);
        assertFalse(tracker.canReuseSnapshot(16_000_000, true, camera, 0, projection));
    }

    @Test
    void latestSubmissionBeforeTheConsumingFrameWins() {
        ShadowSearchTracker tracker = new ShadowSearchTracker();

        tracker.recordSubmissions(7, 8, 0.42f);
        tracker.recordSubmissions(8, 9, 0.47f);

        assertEquals(0.47f, tracker.angleForFrame(0.75f, true));
        assertEquals(0.75f, tracker.angleForFrame(0.75f, true));
    }
}
