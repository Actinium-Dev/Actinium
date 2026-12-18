package net.coderbot.iris.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScrollingTextTest {
    @Test
    void shortTitlesStayCenteredOrMoveClearOfButtons() {
        for (long time : new long[] {0, 500, 3000}) {
            assertEquals(90, GuiUtil.scrollingTextX(100, 30, 130, 20, time));
            assertEquals(110, GuiUtil.scrollingTextX(100, 110, 180, 20, time));
            assertEquals(60, GuiUtil.scrollingTextX(100, 30, 80, 20, time));
        }
    }

    @Test
    void boldOverflowRevealsBothEndsAndReturnsWithoutLeavingAGap() {
        int left = 12;
        int right = 112;
        int normal = right - left;
        int bold = normal + 18;
        boolean sawEnd = false;
        boolean returned = false;
        for (long time = 0; time < 5000; time += 16) {
            assertEquals(left, GuiUtil.scrollingTextX(62, left, right, normal, time));
            int x = GuiUtil.scrollingTextX(62, left, right, bold, time);
            assertTrue(x <= left && x + bold >= right);
            sawEnd |= x + bold == right;
            returned |= sawEnd && x == left;
        }
        assertTrue(returned);
    }
}
