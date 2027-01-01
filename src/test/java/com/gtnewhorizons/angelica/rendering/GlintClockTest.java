package com.gtnewhorizons.angelica.rendering;

import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class GlintClockTest {
    @Test
    void glintClockScalesReplayTimeAndPausesBothScrollAxes() {
        var normal = new Vector4f(GlintClock.inlineTransform(5753, 50));
        var slow = new Vector4f(GlintClock.inlineTransform(5753, 25));
        assertNotEquals(normal.x, slow.x);
        assertNotEquals(normal.y, slow.y);
        assertEquals(normal, GlintClock.inlineTransform(11506, 25));
        var paused = new Vector4f(GlintClock.inlineTransform(5753, 0));
        assertEquals(paused, GlintClock.inlineTransform(3450000, 0));
        assertEquals(normal.z, paused.z);
        assertEquals(normal.w, paused.w);
    }
}
