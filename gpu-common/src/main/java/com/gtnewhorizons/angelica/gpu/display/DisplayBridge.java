package com.gtnewhorizons.angelica.gpu.display;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.SharedDrawable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** Routes legacy display and shared drawable operations to the selected renderer. */
public final class DisplayBridge {
    private static final Set<SharedDrawable> DESTROYED_SHARED_DRAWABLES = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final ThreadLocal<Object> CURRENT_DRAWABLE = new ThreadLocal<>();

    private DisplayBridge() {}

    public static void ensureDrawableInstalled() {
        if (!(Display.getDrawable() instanceof BackendDrawable)) {
            throw new IllegalStateException("GPU display drawable was not installed before context initialization");
        }
    }

    private static boolean sharesDisplay(SharedDrawable drawable) {
        Drawable source = drawable;
        while (source instanceof SharedDrawable shared) source = shared.getSharingDrawable();
        return source instanceof BackendDrawable;
    }

    public static boolean isSharedDrawable(Object drawable) {
        return drawable instanceof SharedDrawable shared && sharesDisplay(shared);
    }

    public static void present() {
        BackendManager.RENDER_BACKEND.handleSwapBuffers();
    }

    public static void releaseRenderThread() {
        BackendManager.RENDER_BACKEND.onRenderThreadReleased(Thread.currentThread());
    }

    public static void makeCurrent(Drawable drawable) throws LWJGLException {
        if (DESTROYED_SHARED_DRAWABLES.contains(drawable)) throw new IllegalStateException("The shared drawable has been destroyed");
        GLStateManager.makeCurrent(drawable);
    }

    public static void releaseContext(Drawable drawable) throws LWJGLException {
        if (isSharedDrawable(drawable) && !isCurrent(drawable)) return;
        GLStateManager.releaseContext(drawable);
    }

    public static void onMadeCurrent(Object drawable) { CURRENT_DRAWABLE.set(drawable); }

    public static void onReleased(Object drawable) {
        if (CURRENT_DRAWABLE.get() == drawable) CURRENT_DRAWABLE.remove();
    }

    public static void clearCurrentDrawable() { CURRENT_DRAWABLE.remove(); }

    public static boolean isCurrent(Drawable drawable) {
        if (drawable instanceof BackendDrawable gpu && gpu.isDestroyed()) return false;
        if (DESTROYED_SHARED_DRAWABLES.contains(drawable)) return false;
        Boolean current = BackendManager.RENDER_BACKEND.handleIsCurrent(drawable);
        if (current != null) return current;
        return CURRENT_DRAWABLE.get() == drawable && BackendManager.RENDER_BACKEND.hasContextOnThread();
    }

    public static void destroySharedDrawable(SharedDrawable drawable) throws LWJGLException {
        if (DESTROYED_SHARED_DRAWABLES.contains(drawable)) return;
        releaseContext(drawable);
        GLStateManager.retireDrawableContext(drawable);
        DESTROYED_SHARED_DRAWABLES.add(drawable);
    }

    public static void setSwapInterval(int interval) {
        BackendManager.RENDER_BACKEND.setVSyncEnabled(interval != 0);
    }

    public static String adapter() { return BackendManager.RENDER_BACKEND.getString(GL11.GL_VENDOR); }
    public static String version() { return BackendManager.RENDER_BACKEND.getString(GL11.GL_VERSION); }
}
