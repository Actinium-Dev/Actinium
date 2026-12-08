package com.dhj.actinium.render.entity;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityPassOrderTest {
    @Test
    void claimedOuterViewSkipsLatePassOneAndCannotClaimTwice() {
        EntityPassOrder order = EntityPassOrder.create();
        RenderWorldRecursionGuard.enter();
        try {
            long outerView = RenderWorldRecursionGuard.outerPassId();

            assertTrue(order.shouldRenderLatePassOne(outerView));
            assertTrue(order.claimEarlyPassOne(outerView));
            assertFalse(order.claimEarlyPassOne(outerView));
            assertFalse(order.shouldRenderLatePassOne(outerView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void untrackedAndNestedViewsAlwaysStayLateWithoutAffectingOuterView() {
        EntityPassOrder order = EntityPassOrder.create();
        long untrackedView = RenderWorldRecursionGuard.outerPassId();
        assertFalse(order.claimEarlyPassOne(untrackedView));
        assertTrue(order.shouldRenderLatePassOne(untrackedView));

        RenderWorldRecursionGuard.enter();
        try {
            long outerView = RenderWorldRecursionGuard.outerPassId();
            assertTrue(order.claimEarlyPassOne(outerView));

            RenderWorldRecursionGuard.enter();
            try {
                long nestedView = RenderWorldRecursionGuard.outerPassId();
                assertFalse(order.claimEarlyPassOne(nestedView));
                assertTrue(order.shouldRenderLatePassOne(nestedView));
            } finally {
                RenderWorldRecursionGuard.exit();
            }

            assertFalse(order.shouldRenderLatePassOne(outerView));
            assertTrue(order.shouldRenderLatePassOne(untrackedView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void nextOuterViewDoesNotInheritPreviousEarlyPassOneClaim() {
        EntityPassOrder order = EntityPassOrder.create();
        long firstView;
        RenderWorldRecursionGuard.enter();
        try {
            firstView = RenderWorldRecursionGuard.outerPassId();
            assertTrue(order.claimEarlyPassOne(firstView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }

        RenderWorldRecursionGuard.enter();
        try {
            long nextView = RenderWorldRecursionGuard.outerPassId();
            assertNotEquals(firstView, nextView);
            assertTrue(order.shouldRenderLatePassOne(nextView));
            assertTrue(order.claimEarlyPassOne(nextView));
            assertFalse(order.shouldRenderLatePassOne(nextView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }
}
