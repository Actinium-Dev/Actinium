package com.dhj.actinium.api.render.upscaling;

/** Inputs or GPU features required by a world rendering provider. */
public enum RenderCapability {
    /** Scene color and a writable native-size color target. */
    COLOR,
    /** Sampleable raw OpenGL window depth at the source size. */
    DEPTH,
    /** Current and previous successful camera matrices, when available. */
    CAMERA_MATRICES,
    /** Motion-vector texture supplied for temporal reconstruction. */
    MOTION_VECTORS,
    /** Requests input-resolution reactive and transparency masks for temporal reconstruction. */
    TEMPORAL_MASKS,
    /** First-person hand matrices when hands are drawn into the world target. */
    HAND_MATRICES,
    /** Control of the world projection offset through a temporal session. */
    PROJECTION_JITTER,
    /** OpenGL compute shader support. */
    COMPUTE_SHADERS
}
