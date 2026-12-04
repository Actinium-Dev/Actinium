package com.gtnewhorizons.angelica.glsm.streaming;

/** Writes one compact submission while its backend-owned upload range is reserved. */
@FunctionalInterface
public interface GpuCubeInputWriter {
    /** Writes all parts and relative cube references before returning the reserved addresses. */
    void write(long partAddress, long referenceAddress);

    /** Supplies local poses referenced by deferred part records, or null for complete CPU rows. */
    default ModelPoseSource poseSource() { return null; }
}
