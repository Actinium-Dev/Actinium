package com.gtnewhorizons.angelica.sdlgpu.resource;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoftwareVertexWorkloadTest {
    @Test
    void smallDrawsUseTheNativeWriterEvenWithFullyResidentSources() {
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(24, 1, 0, 1));
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(216, 1, 0, 4));
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(1024, 1, 0, 16));
    }

    @Test
    void residentLargeDrawsAcceptBothSingleAndSeveralWellOccupiedCommands() {
        assertTrue(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 1, 0, 128));
        assertTrue(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 16, 0, 128));
    }

    @Test
    void dynamicAndMixedSourcesRetainTheNativeUploadPath() {
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 1, 8192, 128));
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 16, 512, 128));
    }

    @Test
    void actualTileOccupancySeparatesSparseCommandsFromDenseCommandCounts() {
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 342, 0, 342));
        assertTrue(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 128, 0, 128));
        assertFalse(SdlSoftwareVertexTransformsImpl.isWorkloadPreferred(8192, 128, 0, 254));
    }
}
