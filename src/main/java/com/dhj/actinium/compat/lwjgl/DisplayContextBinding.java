package com.dhj.actinium.compat.lwjgl;

import com.dhj.actinium.startup.SdlGpuBootstrap;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.context.NativeContextHandle;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import org.lwjgl.opengl.ContextGL;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DrawableGL;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/**
 * Binds LWJGL native context lifetime events to GLSM's per-drawable state.
 */
public final class DisplayContextBinding {
    private static volatile boolean esDisplay;

    private DisplayContextBinding() {
    }

    /** Records the validated API for thread switches that may start without a current context. */
    public static void markEsDisplay() {
        esDisplay = true;
    }

    public static boolean isEsDisplay() {
        return esDisplay;
    }

    // LWJGL probes the desktop-only GL_CONTEXT_PROFILE_MASK when it creates a 3.2 function table.
    public static void checkCapabilityProbe() {
        String version = RENDER_BACKEND.getString(GL11.GL_VERSION);
        if (version == null || !version.startsWith("OpenGL ES ")) return;
        int error = RENDER_BACKEND.getError();
        if (error != GL11.GL_NO_ERROR && error != GL11.GL_INVALID_ENUM) {
            throw new IllegalStateException("LWJGL capability probe failed with GL error 0x" + Integer.toHexString(error));
        }
    }

    public static void bindDisplayContextIfNativeCurrent(DrawableGL drawable) {
        if (SdlGpuBootstrap.isActive()) return;
        final Object contextToken = drawable == null ? null : drawable.getContext();
        final long contextHandle = contextToken == null
            ? 0L
            : ((NativeContextHandle) contextToken).actinium$nativeHandle();
        final long nativeCurrent = WindowBackends.get().currentContextHandle();
        if (nativeCurrent == 0L) {
            GLStateManager.releaseBoundContext();
            return;
        }
        if (contextToken == null || contextHandle != nativeCurrent) {
            assertCurrentBindingMatches(nativeCurrent);
            return;
        }
        GLStateManager.bindDisplayContext(contextToken, nativeCurrent);
    }

    public static ContextGL captureDisplayContextBeforeDestroy(DrawableGL drawable, boolean displayCreated) {
        if (SdlGpuBootstrap.isActive()) return null;
        ContextGL context = displayCreated && drawable != null ? drawable.getContext() : null;
        if (context != null) {
            abortBeforeContextDestroy(context, false, ((NativeContextHandle) (Object) context).actinium$nativeHandle());
        }
        return context;
    }

    public static void bindIfNativeCurrent(Object contextToken, long contextHandle) {
        if (SdlGpuBootstrap.isActive()) return;
        final long nativeCurrent = WindowBackends.get().currentContextHandle();
        if (nativeCurrent == 0L) {
            GLStateManager.releaseBoundContext();
            return;
        }
        if (contextToken == null || contextHandle != nativeCurrent) {
            assertCurrentBindingMatches(nativeCurrent);
            return;
        }
        // Outlands binds the display drawable before Display.create returns and refreshes the legacy caps.
        if (Display.getDrawable() instanceof DrawableGL display && display.getContext() == contextToken) {
            GLStateManager.bindDisplayContext(contextToken, nativeCurrent);
        } else {
            GLStateManager.bindDrawableContext(contextToken, nativeCurrent);
        }
    }

    public static void releaseIfNativeUnbound() {
        if (SdlGpuBootstrap.isActive()) return;
        final long nativeCurrent = WindowBackends.get().currentContextHandle();
        if (nativeCurrent != 0L) {
            assertCurrentBindingMatches(nativeCurrent);
            return;
        }
        GLStateManager.releaseBoundContext();
    }

    public static void registerSharedContext(Object contextToken, long nativeHandle, Object sharedWithToken) {
        if (SdlGpuBootstrap.isActive() && nativeHandle == 0L) return;
        GLStateManager.registerDrawableContext(contextToken);
    }

    public static void abortBeforeContextDestroy(Object contextToken, boolean shared, long nativeHandle) {
        if (!SdlGpuBootstrap.isActive() && nativeHandle != 0L
            && WindowBackends.get().currentContextHandle() == nativeHandle) {
            GpuTimings.closeCurrentContext();
        }
    }

    public static void retireDestroyedContext(Object contextToken, long nativeHandle) {
        if (nativeHandle <= 0L) {
            GpuTimings.retireContext(contextToken);
            GLStateManager.retireDrawableContext(contextToken);
        }
    }

    public static void retireDestroyedDisplayContext(Object contextToken) {
        esDisplay = false;
        if (contextToken != null) {
            GpuTimings.retireContext(contextToken);
            GLStateManager.retireDisplayContext(contextToken);
        }
    }

    private static void assertCurrentBindingMatches(long nativeCurrent) {
        if (GLStateManager.getBoundContextHandle() != nativeCurrent) {
            throw new IllegalStateException(
                "LWJGL native context 0x" + Long.toHexString(nativeCurrent)
                    + " does not match the GLSM thread binding");
        }
    }
}
