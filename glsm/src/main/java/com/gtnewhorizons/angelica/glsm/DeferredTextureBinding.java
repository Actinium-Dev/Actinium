package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.Map;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/** Keeps a collected model's material separate from the texture currently bound for actual draws. */
public final class DeferredTextureBinding {

    private DeferredTextureBinding() {}

    /** Records an already loaded unit-zero material without changing the backend or vanilla mirrors. */
    public static void defer(int texture) {
        final GLContextState state = GLStateManager.ctx();
        state.invalidateModelDrawInputs();
        RenderCaptures.event(CaptureEvidence.STATE, "texture_deferred", () -> Map.of(
            "texture", texture, "previous", state.deferredTexture2D), CaptureStackSite.CHANGE);
        state.deferredTexture2D = texture;
    }

    /** Supplies the logical material only to the model collector; physical GLSM getters stay unchanged. */
    public static int modelTexture(GLContextState state) {
        return state.activeTextureUnit.getValue() == 0 && state.deferredTexture2D >= 0
            ? state.deferredTexture2D : GLSMTextures.getBoundTextureForServerState(state);
    }

    /** Applies a material before a caller observes or uses it, excluding the batch's own state scope. */
    public static void consume() {
        final GLContextState state = GLStateManager.ctx();
        if (state.deferredTexture2D >= 0 && GLStateManager.isMainThread() && !BatchStateGuard.isSuspended()) consumeNow(state);
    }

    /** Completes the pending bind at a pass, context, or external callback boundary. */
    public static void consumeNow() {
        final GLContextState state = GLStateManager.ctx();
        if (state.deferredTexture2D >= 0 && GLStateManager.isMainThread()) consumeNow(state);
    }

    private static void consumeNow(GLContextState state) {
        final int texture = state.deferredTexture2D;
        state.deferredTexture2D = -1;
        final int unit = state.activeTextureUnit.getValue();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        RenderCaptures.event(CaptureEvidence.STATE, "texture_consumed", () -> Map.of(
            "texture", texture, "restoredUnit", unit), CaptureStackSite.CHANGE);
    }
}
