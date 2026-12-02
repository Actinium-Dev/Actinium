package com.dhj.actinium.render.fps;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GuiWorldCadenceTest {
    @Test
    void fractionalDisplayIntervalsDoNotAccumulateDrift() {
        int draws = 0;
        long deadline = 0;
        for (int frame = 0; frame < 121 * 10; frame++) {
            long now = frame * 1_000_000_000L / 121;
            if (now >= deadline) {
                draws++;
                deadline = GuiWorldFrames.nextDeadline(now, deadline, 15);
            }
        }
        assertEquals(150, draws);
    }

    @Test
    void aStallSchedulesOneNewPeriodFromTheCurrentFrame() {
        long stalled = 800_000_000L;
        assertEquals(stalled + 100_000_000L, GuiWorldFrames.nextDeadline(stalled, 100_000_000L, 10));
    }
}
