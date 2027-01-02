package com.gtnewhorizons.angelica.gpu.display;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.ContextGL;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DrawableGL;
import org.lwjgl.opengl.GL11;

/** Provides a stable context token for a non-OpenGL window. */
public class BackendDrawable extends DrawableGL {
    private boolean destroyed;

    public BackendDrawable() {
        super(new ContextGL(0L, 0L, true));
    }

    @Override public void makeCurrent() throws LWJGLException {
        if (destroyed) throw new IllegalStateException("The display drawable has been destroyed");
        DisplayBridge.makeCurrent(this);
    }

    @Override public void releaseContext() throws LWJGLException {
        DisplayBridge.releaseContext(this);
    }

    @Override public boolean isCurrent() { return DisplayBridge.isCurrent(this); }

    @Override public ContextGL createSharedContext() {
        if (destroyed) throw new IllegalStateException("The display drawable has been destroyed");
        return new ContextGL(0L, 0L, true);
    }

    @Override public void destroy() {
        if (destroyed) return;
        DisplayBridge.releaseRenderThread();
        DisplayBridge.onReleased(this);
        GLStateManager.retireDisplayContext(this);
        destroyed = true;
    }

    public boolean isDestroyed() { return destroyed; }
    @Override public void checkGLError() { GLStateManager.checkGLError(); }
    @Override public void setSwapInterval(int interval) { DisplayBridge.setSwapInterval(interval); }
    @Override public void swapBuffers() { DisplayBridge.present(); }
    @Override public void initContext(float red, float green, float blue) {
        GLStateManager.glClearColor(red, green, blue, 0.0f);
        GLStateManager.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }
    public long getSdlWindowId() { return Display.getWindow(); }
}
