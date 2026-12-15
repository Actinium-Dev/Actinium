package com.dhj.actinium.render.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DroppedItemLimiterTest {
    private final DroppedItemLimiter limiter = DroppedItemLimiter.create();

    @Test
    void keepsTheWholeFirstBucketOverTheLimitAndRecoversAtTheLimit() {
        limiter.beginView(1L, 2);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 3.99));
        assertTrue(limiter.shouldRender(3, 4.0));
        assertTrue(limiter.shouldRender(4, 12.0));

        limiter.beginView(2L, 2);
        assertTrue(limiter.shouldRender(3, 7.99));
        assertFalse(limiter.shouldRender(4, 8.0));

        limiter.beginView(3L, 2);
        assertTrue(limiter.shouldRender(4, 64.0));
    }

    @Test
    void distinguishesDistantDropsAtHighRenderDistances() {
        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(1, 33 * 33));
        assertTrue(limiter.shouldRender(2, 35 * 35));
        assertTrue(limiter.shouldRender(3, 39 * 39));

        limiter.beginView(2L, 1);
        assertTrue(limiter.shouldRender(2, 35 * 35));
        assertFalse(limiter.shouldRender(3, 39 * 39));
    }

    @Test
    void hiddenItemsDetermineTheCutoffForTheNextView() {
        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 2.0));

        limiter.beginView(2L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertFalse(limiter.shouldRender(2, 8.0));
        assertFalse(limiter.shouldRender(3, 12.0));

        limiter.beginView(3L, 1);
        assertTrue(limiter.shouldRender(2, 8.0));
        assertFalse(limiter.shouldRender(3, 12.0));
    }

    @Test
    void bothPassesShareOneViewAndCountEachEntityOnce() {
        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 8.0));

        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(3, 12.0));

        limiter.beginView(2L, 1);
        assertTrue(limiter.shouldRender(2, 8.0));
        assertFalse(limiter.shouldRender(3, 12.0));
    }

    @Test
    void switchingToUnlimitedClearsTheActiveCutoff() {
        int farItem = DroppedItemLimiter.UNLIMITED + 2;
        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 2.0));

        limiter.beginView(2L, 1);
        for (int id = 1; id < farItem; id++) {
            assertTrue(limiter.shouldRender(id, 1.0));
        }
        assertFalse(limiter.shouldRender(farItem, 64.0));

        limiter.beginView(3L, DroppedItemLimiter.UNLIMITED);
        assertTrue(limiter.shouldRender(farItem, 64.0));

        limiter.beginView(4L, 1);
        assertTrue(limiter.shouldRender(farItem, 64.0));
    }

    @Test
    void worldResetClearsTheCutoffAndPendingCounts() {
        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 2.0));

        limiter.beginView(2L, 1);
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 2.0));
        assertFalse(limiter.shouldRender(3, 64.0));

        limiter.reset();
        limiter.beginView(1L, 1);
        assertTrue(limiter.shouldRender(3, 64.0));
        assertTrue(limiter.shouldRender(1, 1.0));
        assertTrue(limiter.shouldRender(2, 2.0));

        limiter.beginView(2L, 1);
        assertFalse(limiter.shouldRender(3, 64.0));
    }
}
