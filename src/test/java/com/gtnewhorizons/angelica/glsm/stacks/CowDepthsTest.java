package com.gtnewhorizons.angelica.glsm.stacks;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CowDepthsTest {
    @Test
    void discardsOnlySnapshotsAtOrAboveTheAbortedDepth() {
        final CowDepths depths = new CowDepths();
        depths.claim(1);
        depths.claim(2);
        depths.claim(3);

        depths.discardAtOrAbove(2);

        assertEquals(0, depths.top());
        assertTrue(depths.claimedAt(1));
        assertFalse(depths.claimedAt(2));
        assertFalse(depths.claimedAt(3));
        assertEquals(0, depths.pop());
        assertTrue(depths.isEmpty());
    }

    @Test
    void preservesUnconditionalSlotsWhenRollingBackAttributeDepths() {
        final CowDepths depths = new CowDepths();
        depths.claimUnconditional();
        depths.claim(2);
        depths.claim(3);

        depths.discardAtOrAbove(3);
        assertTrue(depths.claimedAt(2));

        depths.discardAtOrAbove(1);
        assertTrue(depths.claimedAt(-1));
        assertEquals(0, depths.top());

        depths.discardAtOrAbove(1);
        assertEquals(0, depths.pop());
        assertTrue(depths.isEmpty());
    }

    @Test
    void handlesEmptyAndShallowerStacksWithoutDroppingLiveClaims() {
        final CowDepths depths = new CowDepths();
        depths.discardAtOrAbove(1);
        assertTrue(depths.isEmpty());

        depths.claim(1);
        depths.discardAtOrAbove(4);
        assertTrue(depths.claimedAt(1));
        assertFalse(depths.claimedAt(4));
    }
}
