package com.dhj.actinium.compat.replaymod;

import com.gtnewhorizons.angelica.rendering.GlintClock;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReplayCaptureTest {
    @Test
    void playbackUsesTheSenderAndEachExportFrameSharesOneClockUntilItExits() {
        long before = GlintClock.millis();
        ReplayCapture.Camera camera = new ReplayCapture.Camera() {};
        try {
            GlintClock.beginFrame(61_000L);
            assertEquals(61_000L, ReplayCapture.glintTime(null, args -> 5L));
            assertEquals(5L, ReplayCapture.glintTime(camera, args -> 5L));
            assertThrows(IllegalStateException.class, () ->
                ReplayCapture.renderWorld(false, 800L, 0.25F, 42_000_800L, args -> {
                    assertEquals(42L, GlintClock.millis());
                    assertEquals(42L, ReplayCapture.glintTime(camera, ignored -> 5L));
                    throw new IllegalStateException("failed frame");
                }));
            assertEquals(61_000L, GlintClock.millis());
            assertEquals(5L, ReplayCapture.glintTime(camera, args -> 5L));
        } finally {
            GlintClock.beginFrame(before);
        }
    }
}
