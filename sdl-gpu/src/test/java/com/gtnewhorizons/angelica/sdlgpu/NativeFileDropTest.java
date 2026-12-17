package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_DROP_FILE;
import static org.lwjgl.sdl.SDLEvents.SDL_FlushEvent;
import static org.lwjgl.sdl.SDLEvents.SDL_PushEvent;
import static org.lwjgl.sdl.SDLVideo.SDL_CreateWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_DestroyWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowID;
import static org.lwjgl.sdl.SDLVideo.SDL_WINDOW_HIDDEN;

@Tag("sdl-gpu-device")
class NativeFileDropTest {
    @Test
    void openingAndClosingTheScreenScopesQueuedPathsToTheClaimedWindow() {
        SdlTestDevice.create();
        var backend = new SDLGPURenderBackend();
        long window = SDL_CreateWindow("File drop", 64, 64, SDL_WINDOW_HIDDEN);
        try {
            assertNotEquals(0L, window, SDLError::SDL_GetError);
            SDLGPUGate.device().claimWindow(window);
            int id = SDL_GetWindowID(window);
            assertTrue(backend.supportsFileDrop());
            backend.startFileDrop();
            backend.startFileDrop();
            drop(id, "example.zip");
            drop(id, "folder");
            assertEquals(List.of("example.zip", "folder"), backend.pollDroppedFiles());
            assertTrue(backend.pollDroppedFiles().isEmpty());

            drop(id, "pending.zip");
            backend.stopFileDrop();
            drop(id, "closed.zip");
            backend.startFileDrop();
            drop(id, "settings.txt");
            assertEquals(List.of("settings.txt"), backend.pollDroppedFiles());
        } finally {
            backend.stopFileDrop();
            SDLGPUGate.device().destroyDevice();
            if (window != 0) SDL_DestroyWindow(window);
        }
    }

    private static void drop(int windowId, String name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SDL_Event event = SDL_Event.calloc(stack).type(SDL_EVENT_DROP_FILE);
            event.drop().windowID(windowId).data(stack.UTF8(name));
            assertTrue(SDL_PushEvent(event), SDLError::SDL_GetError);
            SDL_FlushEvent(SDL_EVENT_DROP_FILE);
        }
    }
}
