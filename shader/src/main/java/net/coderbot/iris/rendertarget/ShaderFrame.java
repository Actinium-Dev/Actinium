package net.coderbot.iris.rendertarget;

/**
 * Shader-pack textures borrowed for the current host callback. Zero denotes an absent texture.
 * Color is supplied before final processing only. Jitter is the pack's additional projection offset
 * in input pixels, positive right and up, excluding the offset already applied by the host.
 */
public record ShaderFrame(int colorTexture, int colorFormat, int width, int height,
                          int motionTexture, Coverage coverage, int exposureTexture, int reactiveMaskTexture,
                          int transparencyMaskTexture, ColorSpace colorSpace, float jitterX, float jitterY,
                          int depthBeforeHandTexture, int depthBeforeTranslucentsTexture, int motionMaskTexture) {
    /** Identifies which pixels the pack reprojects from the current frame to the previous frame. */
    public enum Coverage {
        /** The pack reconstructs camera motion alone. */
        CAMERA,
        /** A nonzero red channel in the motion mask selects pixels supplied by the pack. */
        DYNAMIC_OBJECTS,
        /** The pack supplies a complete texture, including camera and object motion. */
        CAMERA_AND_DYNAMIC_OBJECTS
    }

    /** Transfer function of the selected scene, or of final color for auxiliary-only declarations. */
    public enum ColorSpace {
        /** The pack has not specified a transfer function. */
        UNKNOWN,
        /** Linear light, including floating-point HDR. */
        LINEAR,
        /** Standard sRGB transfer function. */
        SRGB
    }
}
