package com.dhj.actinium.render.frame;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FramePacerLogTest {
    @Test
    void describesUnknownRefreshRateWithoutPacingStateNoise() {
        assertEquals("Frame pacing: vsync, refresh rate unknown, cap 60",
                FramePacer.pacingLine(VSyncMode.ON, 0, 60, 60));
    }

    @Test
    void keepsMailboxRefreshAndEffectiveCap() {
        assertEquals("Frame pacing: mailbox 144Hz, cap 50 -> 48",
                FramePacer.pacingLine(VSyncMode.MAILBOX, 144, 50, 48));
    }
}
