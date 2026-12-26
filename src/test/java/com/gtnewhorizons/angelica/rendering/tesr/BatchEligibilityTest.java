package com.gtnewhorizons.angelica.rendering.tesr;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility.DENIED;
import static com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility.SAFE;
import static com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchEligibilityTest {
    @AfterEach
    void reset() {
        BatchEligibility.reset();
    }

    @Test
    void tessellatorOnlyRendererCanQualifyDuringItsFirstImmediateDraws() {
        assertFalse(BatchEligibility.begin(UNKNOWN, 0));
        BatchEligibility.observeEntityGeometry();
        BatchEligibility.beginExpectedDraws(0);
        BatchEligibility.endExpectedDraws(1);
        assertEquals(SAFE, BatchEligibility.end(UNKNOWN, 1));
    }

    @Test
    void layerFallbackRestoresParentAndAllowsTheFollowingLayerToQualify() {
        BatchEligibility.begin(UNKNOWN, 0);
        BatchEligibility.beginIsolated(UNKNOWN, 0);
        BatchEligibility.onUncapturedState();
        BatchEligibility.endEntityLayer(UNKNOWN, 2);
        BatchEligibility.beginIsolated(UNKNOWN, 2);
        BatchEligibility.onPartFallback(2, 3);
        BatchEligibility.endEntityLayer(UNKNOWN, 3);
        assertEquals(SAFE, BatchEligibility.end(UNKNOWN, 3));

        assertTrue(BatchEligibility.begin(SAFE, 3));
        BatchEligibility.onPartQueued();
        BatchEligibility.beginIsolated(SAFE, 3);
        BatchEligibility.onUncapturedState();
        assertFalse(BatchEligibility.batchingAllowed());
        BatchEligibility.endEntityLayer(SAFE, 5);
        assertTrue(BatchEligibility.batchingAllowed());
        BatchEligibility.onPartQueued();
        assertEquals(SAFE, BatchEligibility.end(SAFE, 5));
    }

    @Test
    void immediateBoundaryOrdersForeignDrawsOnlyInTheirOwnScope() {
        assertTrue(BatchEligibility.begin(SAFE, 0));
        BatchEligibility.onPartQueued();
        BatchEligibility.onBatchFlushed(1);
        BatchEligibility.onOrderedImmediateDraw(1);
        BatchEligibility.onOrderedImmediateDraw(1);
        BatchEligibility.onDrawSubmitted(1, 3);
        assertTrue(BatchEligibility.batchingAllowed());
        assertEquals(SAFE, BatchEligibility.end(SAFE, 4));

        BatchEligibility.begin(SAFE, 4);
        BatchEligibility.onPartQueued();
        BatchEligibility.onOrderedImmediateDraw(4);
        BatchEligibility.onDrawSubmitted(4, 1);
        BatchEligibility.onDrawSubmitted(5, 1);
        assertEquals(DENIED, BatchEligibility.end(SAFE, 6));
    }
}
