package com.gtnewhorizons.angelica.api.window;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.rendering.ExtraWindow;

/** Shows textures in SDL windows owned by the caller. Call these methods on the render thread. */
public final class WindowSurfaces {

    private WindowSurfaces() {}

    /** @return Whether the active renderer supports extra SDL windows. */
    public static boolean isSupported() {
        return GLStateManager.extraWindowFlags() != RenderBackend.NO_EXTRA_WINDOWS;
    }

    /** @return The flags SDL_CreateWindow needs for the current renderer. Add your own to them. */
    public static long windowFlags() {
        return GLStateManager.extraWindowFlags();
    }

    /**
     * The caller creates and destroys the window on SDL's main thread.
     *
     * @throws IllegalStateException If the renderer cannot use the window.
     */
    public static WindowSurface open(long sdlWindow) {
        if (!isSupported()) throw new IllegalStateException("The active renderer does not support extra SDL windows");
        return ExtraWindow.open(sdlWindow);
    }
}
