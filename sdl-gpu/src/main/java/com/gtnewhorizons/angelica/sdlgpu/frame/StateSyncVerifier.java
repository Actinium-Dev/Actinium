package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;

import java.util.Map;

/** Records cache differences at the SDL submission checkpoint. */
public final class StateSyncVerifier {

    private StateSyncVerifier() {}

    public static void verify(int glsmVao, int backendVao, int glsmDrawFbo, int backendDrawFbo, int glsmReadFbo, int backendReadFbo, int glsmTextureUnit, int backendTextureUnit) {
        check("vao", glsmVao, backendVao);
        check("drawFramebuffer", glsmDrawFbo, backendDrawFbo);
        check("readFramebuffer", glsmReadFbo, backendReadFbo);
        check("activeTextureUnit", glsmTextureUnit, backendTextureUnit);
    }

    private static void check(String what, int glsm, int backend) {
        if (glsm == backend) return;
        RenderCaptures.event(CaptureEvidence.STATE, "sdl_state_difference", () -> Map.of(
            "state", what, "glsm", glsm, "backend", backend, "source", "sdl_context_state"), CaptureStackSite.DETECTION);
    }
}
