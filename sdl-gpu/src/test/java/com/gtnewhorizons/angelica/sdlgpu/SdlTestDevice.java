package com.gtnewhorizons.angelica.sdlgpu;

import org.lwjgl.opengl.Display;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Initializes the Outlands display used by the offscreen GPU backend. */
public final class SdlTestDevice {
    private SdlTestDevice() {}

    public static void create() {
        // Display queries the desktop mode on Foundation's event loop during class initialization.
        CompletableFuture.runAsync(Display::getDesktopDisplayMode,
                task -> MainThreadExecutor.start("SDL test display", task)).join();
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(SDLGPUGate.device().createDevice(), SDLError::SDL_GetError);
    }
}
