package com.gtnewhorizons.angelica.glsm.debug;

import java.util.Map;

/** Supplies optional pixel evidence to the selected manual rendering operation. */
public interface RenderPixelDiagnostics {
    /** Gates metadata extraction and readback on the active selection and pixel evidence option. */
    boolean isEnabled();
    /** Samples the current draw framebuffer at viewport-relative points, including available depth. */
    void captureFramebuffer(String label, int colorAttachments);
    /** Samples named level-zero 2D textures, retaining aliases and resource identities. */
    void captureTextures(String label, Map<String, Integer> textures);
    /** Samples active 2D sampler uniforms, including arrays, with their assigned units. */
    void capturePass(String label, Map<String, Integer> targets);
    /** Exports every requested atlas mip level under a resource operation in the current session. */
    void exportTexture(String name, int texture, int levels, long graphicsContext);
}
