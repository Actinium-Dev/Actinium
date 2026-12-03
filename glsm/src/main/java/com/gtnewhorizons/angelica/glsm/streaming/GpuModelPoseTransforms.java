package com.gtnewhorizons.angelica.glsm.streaming;

/** Evaluates local model poses once per source version and scatters rows into submitted parts. */
public interface GpuModelPoseTransforms {
    /** Replaces only the affine rows of parts marked with a deferred node index. */
    void apply(ModelPoseSource source, int targetPartBuffer, long targetPartOffset, int partCount);

    /** Reports native and GPU storage retained by this evaluator. */
    long allocatedBytes();

    /** Releases programs and model input/output resources. */
    void destroy();
}
