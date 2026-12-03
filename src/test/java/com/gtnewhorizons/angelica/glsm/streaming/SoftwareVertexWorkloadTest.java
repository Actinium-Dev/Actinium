package com.gtnewhorizons.angelica.glsm.streaming;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoftwareVertexWorkloadTest {
    @Test
    void smallDrawsUseTheNativeWriterForResidentOrDynamicSources() {
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(24, 1, 0, 1));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(216, 1, 0, 4));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(1024, 1, 0, 16));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(24, 1, 24, 1));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(216, 1, 216, 4));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(1024, 1, 1024, 16));
    }

    @Test
    void residentLargeDrawsAcceptBothSingleAndSeveralWellOccupiedCommands() {
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 1, 0, 128));
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 16, 0, 128));
    }

    @Test
    void dynamicAndMixedSourcesUseComputeForTheMeasuredLargeDenseCommandRange() {
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 1, 8192, 128));
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 16, 8192, 128));
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 2, 4096, 128));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 128, 8192, 128));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 1, -1, 128));
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 1, 8193, 128));
    }

    @Test
    void residentSourcesUseComputeForMeasuredShortAndDenseCommandBatches() {
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 342, 0, 342));
        assertTrue(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 128, 0, 128));
    }

    @Test
    void dynamicSourcesKeepTheNativeWriterForSparseTilesOrManyCommands() {
        assertFalse(GlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 342, 8192, 342));
    }
}
