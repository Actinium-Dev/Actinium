package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/** Keeps a collected model's material separate from the texture currently bound for actual draws. */
public final class DeferredTextureBinding {
    private static long deferred;
    private static long replaced;
    private static long consumed;
    private static long physical;
    private static boolean entityDiagnosticsEnabled;

    private DeferredTextureBinding() {}

    /** Enables the existing counters from the host's entity diagnostics option. */
    public static void setEntityDiagnosticsEnabled(boolean enabled) {
        entityDiagnosticsEnabled = enabled;
    }

    private static boolean diagnosticsEnabled() {
        return entityDiagnosticsEnabled || GLSMPerfDebug.isEnabled();
    }

    /** Records an already loaded unit-zero material without changing the backend or vanilla mirrors. */
    public static void defer(int texture) {
        final GLContextState state = GLStateManager.ctx();
        state.invalidateModelDrawInputs();
        if (diagnosticsEnabled()) {
            deferred++;
            if (state.deferredTexture2D >= 0) replaced++;
        }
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
        if (diagnosticsEnabled()) consumed++;
    }

    /** Counts backend binds executed by GLSMTextures while either diagnostics option is enabled. */
    static void physicalBind() { if (diagnosticsEnabled()) physical++; }

    /** Returns the cumulative diagnostic count of collected bindings. */
    public static long deferredCount() { return deferred; }
    /** Returns the cumulative count of bindings superseded before any physical consumer. */
    public static long replacedCount() { return replaced; }
    /** Returns the cumulative count of logical bindings consumed by actual state users. */
    public static long consumedCount() { return consumed; }
    /** Returns the cumulative count of backend texture bindings executed by GLSMTextures. */
    public static long physicalCount() { return physical; }
}
