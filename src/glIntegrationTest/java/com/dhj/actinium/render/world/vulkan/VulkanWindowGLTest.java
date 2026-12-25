package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.lwjgl.MainThread;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.GDI32;
import org.lwjgl.system.windows.RECT;
import org.lwjgl.system.windows.User32;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardFocus;
import static org.lwjgl.sdl.SDLMouse.SDL_GetMouseFocus;
import static org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_GetCurrentContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_GetCurrentWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowProperties;
import static org.lwjgl.sdl.SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER;

@EnabledOnOs(OS.WINDOWS)
final class VulkanWindowGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void childHasDedicatedSurfaceAndRespondsWhileTheHostIsWaiting() {
        assertNull(VulkanWindow.unsupported());
        int properties = SDL_GetWindowProperties(window);
        long parent = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0);
        long keyboard = SDL_GetKeyboardFocus();
        long mouse = SDL_GetMouseFocus();
        RenderSize initial = new RenderSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        VulkanWindow child = VulkanWindow.open(window, initial);
        long hwnd = child.hwnd();
        try (child) {
            assertNotEquals(parent, hwnd);
            assertEquals(parent, User32.GetWindowLongPtr(hwnd, User32.GWL_HWNDPARENT));
            assertEquals(child.hinstance(), User32.GetWindowLongPtr(hwnd, User32.GWL_HINSTANCE));
            assertNotEquals(0, User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_CHILD);
            assertNotEquals(0, User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_DISABLED);
            assertNotEquals(0, User32.GetWindowLongPtr(hwnd, User32.GWL_EXSTYLE) & User32.WS_EX_NOACTIVATE);
            assertEquals(0, User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_VISIBLE);
            assertSize(hwnd, initial);
            long dc = User32.GetDC(hwnd);
            assertNotEquals(0, dc);
            try {
                assertEquals(0, GDI32.GetPixelFormat(null, dc));
            } finally {
                assertTrue(User32.ReleaseDC(hwnd, dc));
            }
            child.visible(true);
            assertNotEquals(0, User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_VISIBLE);
            RenderSize resized = new RenderSize(WINDOW_WIDTH - 3, WINDOW_HEIGHT - 7);
            child.resize(resized);
            assertSize(hwnd, resized);
            assertTrue(User32.SendMessage(null, hwnd, User32.WM_GETTEXTLENGTH, 0, 0));
            child.visible(false);
            assertEquals(0, User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_VISIBLE);
            assertEquals(keyboard, SDL_GetKeyboardFocus());
            assertEquals(mouse, SDL_GetMouseFocus());
            assertEquals(context, SDL_GL_GetCurrentContext());
            assertEquals(window, SDL_GL_GetCurrentWindow());
        }
        child.close();
        assertThrows(IllegalStateException.class, child::hwnd);
        assertThrows(IllegalStateException.class, () -> child.resize(initial));
        assertThrows(IllegalStateException.class, () -> child.visible(true));
        try (MemoryStack stack = MemoryStack.stackPush()) {
            assertFalse(User32.GetWindowRect(null, hwnd, RECT.malloc(stack)));
        }
        assertEquals(context, SDL_GL_GetCurrentContext());
    }

    @Test
    void rejectingAnAbsentParentKeepsTheFixtureAndNextSessionUsable() {
        RenderSize size = new RenderSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        assertThrows(IllegalArgumentException.class, () -> VulkanWindow.open(0, size));
        for (int i = 0; i < 2; i++) {
            try (VulkanWindow child = VulkanWindow.open(window, size)) {
                assertSize(child.hwnd(), size);
            }
        }
    }

    @Test
    void anOldCancellationCannotDetachAReactivatedPresenter() {
        AtomicInteger calls = new AtomicInteger();
        Runnable callback = calls::incrementAndGet;
        Runnable first = VulkanWindow.onParentClosing(callback);
        first.run();
        Runnable second = VulkanWindow.onParentClosing(callback);
        try {
            first.run();
            assertThrows(IllegalStateException.class, () -> VulkanWindow.onParentClosing(callback));
            OutlandsWindow.beforeDestroy();
            OutlandsWindow.beforeDestroy();
            assertEquals(1, calls.get());
        } finally {
            second.run();
        }
    }

    @Test
    void rendersAndClosesFromTheClientThreadWhileOutlandsOwnsTheParent() {
        CompletableFuture.runAsync(() -> {
            RenderSize size = new RenderSize(WINDOW_WIDTH, WINDOW_HEIGHT);
            assertThrows(IllegalStateException.class, () -> VulkanWindow.open(window, size));
            VulkanWindow child = MainThread.runOnMainThread(() -> VulkanWindow.open(window, size));
            try (child) {
                child.visible(true);
                RenderSize resized = new RenderSize(size.width() / 2, size.height());
                child.resize(resized);
                assertSize(child.hwnd(), resized);
                assertTrue(User32.SendMessage(null, child.hwnd(), User32.WM_GETTEXTLENGTH, 0, 0));
                Runnable cancel = VulkanWindow.onParentClosing(child::close);
                try {
                    OutlandsWindow.beforeDestroy();
                    assertThrows(IllegalStateException.class, child::hwnd);
                } finally {
                    cancel.run();
                }
            }
        }, task -> MainThreadExecutor.start("Vulkan test client", task)).join();
        assertEquals(context, SDL_GL_GetCurrentContext());
    }

    private static void assertSize(long hwnd, RenderSize size) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            RECT area = RECT.malloc(stack);
            assertTrue(User32.GetWindowRect(null, hwnd, area));
            assertEquals(size.width(), area.right() - area.left());
            assertEquals(size.height(), area.bottom() - area.top());
        }
    }
}
