package com.dhj.actinium.render.terrain;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainViewChangesTest {
    private final TerrainViewChanges changes = new TerrainViewChanges();
    private final Vector3f offset = new Vector3f();

    @Test
    void zoomAccumulatesAcrossFramesButRotationAtFixedDistanceDoesNotRefresh() {
        assertTrue(changes.update(1, 1, offset.set(0, 0, 4)));
        assertFalse(changes.update(1, 1, offset.rotateY(0.35f)));
        assertFalse(changes.update(1, 1, offset.set(0, 0, 4.00005f)));
        assertFalse(changes.update(1, 1, offset.set(0, 0, 4.00010f)));
        assertTrue(changes.update(1, 1, offset.set(0, 0, 4.00015f)));
        assertTrue(changes.update(1, 1, offset.set(0, 0, 1)));
    }

    @Test
    void firstPersonIgnoresBobbingButTracksProjectionViewAndWorldChanges() {
        assertTrue(changes.update(0, 1, offset));
        assertFalse(changes.update(0, 1, offset.set(0, 0.1f, 0)));
        assertTrue(changes.update(0, 2, offset));
        assertTrue(changes.update(1, 2, offset));
        assertTrue(changes.update(2, 2, offset));
        assertFalse(changes.update(2, 2, offset));
        changes.reset();
        assertTrue(changes.update(2, 2, offset));
    }
}
