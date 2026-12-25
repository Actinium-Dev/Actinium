package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.world.RenderSize;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.Kernel32;
import org.lwjgl.system.windows.MSG;
import org.lwjgl.system.windows.User32;
import org.lwjgl.system.windows.WNDCLASSEX;
import org.lwjgl.system.windows.WindowProc;

import java.nio.IntBuffer;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowFlags;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowProperties;
import static org.lwjgl.sdl.SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER;
import static org.lwjgl.sdl.SDLVideo.SDL_PROP_WINDOW_WIN32_INSTANCE_POINTER;
import static org.lwjgl.sdl.SDLVideo.SDL_WINDOW_OPENGL;
import static org.lwjgl.system.MemoryUtil.memAddress;

/** Win32 WSI may synchronously send messages while the render thread is inside a Vulkan call. */
final class VulkanWindowImpl implements VulkanWindow {
    private final long instance;
    private final Consumer<Runnable> parentThread;
    private final CompletableFuture<Void> opened = new CompletableFuture<>();
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private volatile long handle;
    private volatile boolean closing;
    private RenderSize size;
    private boolean visible;

    static VulkanWindow open(long sdlParent, RenderSize size, Consumer<Runnable> parentThread) {
        Objects.requireNonNull(size, "size");
        if (sdlParent == 0 || (SDL_GetWindowFlags(sdlParent) & SDL_WINDOW_OPENGL) == 0) {
            throw new IllegalArgumentException("Expected an OpenGL SDL parent window");
        }
        int properties = SDL_GetWindowProperties(sdlParent);
        if (properties == 0) throw new IllegalStateException("SDL_GetWindowProperties failed: " + SDL_GetError());
        long parent = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0);
        long instance = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WIN32_INSTANCE_POINTER, 0);
        if (parent == 0 || instance == 0) throw new IllegalStateException("SDL did not supply the Win32 window handles");
        var window = new VulkanWindowImpl(instance, size, parentThread);
        Thread thread = new Thread(() -> window.run(parent), "Actinium Vulkan window");
        thread.setDaemon(true);
        thread.start();
        awaitOnParent(window.opened);
        return window;
    }

    private VulkanWindowImpl(long instance, RenderSize size, Consumer<Runnable> parentThread) {
        this.instance = instance;
        this.size = size;
        this.parentThread = parentThread;
    }

    private void run(long parent) {
        try (MemoryStack stack = MemoryStack.stackPush(); WindowProc procedure = WindowProc.create(this::windowProc)) {
            IntBuffer error = stack.callocInt(1);
            String name = "ActiniumVulkan" + Kernel32.GetCurrentThreadId();
            WNDCLASSEX type = WNDCLASSEX.calloc(stack).cbSize(WNDCLASSEX.SIZEOF).hInstance(instance)
                .lpszClassName(stack.UTF16(name)).lpfnWndProc(procedure);
            if (User32.RegisterClassEx(error, type) == 0) throw failure("RegisterClassEx", error);
            try {
                handle = User32.CreateWindowEx(error, User32.WS_EX_NOACTIVATE | User32.WS_EX_NOPARENTNOTIFY,
                    name, "Actinium Vulkan", User32.WS_CHILD | User32.WS_DISABLED | User32.WS_CLIPSIBLINGS,
                    0, 0, size.width(), size.height(), parent, 0, instance, 0);
                if (handle == 0) throw failure("CreateWindowEx", error);
                try {
                    opened.complete(null);
                    dispatch(MSG.malloc(stack), error);
                } finally {
                    if (handle != 0 && !User32.DestroyWindow(error, handle)) throw failure("DestroyWindow", error);
                }
            } finally {
                if (!User32.UnregisterClass(error, name, instance)) throw failure("UnregisterClass", error);
            }
        } catch (RuntimeException | Error failure) {
            if (!opened.completeExceptionally(failure)) {
                LogManager.getLogger("Actinium/Vulkan").error("Presentation window failed", failure);
            }
            stopped.completeExceptionally(failure);
            return;
        }
        stopped.complete(null);
    }

    private void dispatch(MSG message, IntBuffer error) {
        while (handle != 0) {
            int result = User32.nGetMessage(memAddress(error), message.address(), 0, 0, 0);
            if (result == -1) throw failure("GetMessage", error);
            if (result == 0 || closing && message.hwnd() == handle && message.message() == User32.WM_APP) return;
            User32.TranslateMessage(message);
            User32.DispatchMessage(message);
        }
    }

    private long windowProc(long hwnd, int message, long wParam, long lParam) {
        if (message == User32.WM_NCHITTEST) return User32.HTTRANSPARENT;
        if (message == User32.WM_ERASEBKGND) return 1;
        if (message == User32.WM_CLOSE) return 0;
        if (message == User32.WM_NCDESTROY) {
            handle = 0;
            if (!User32.PostMessage(null, 0, User32.WM_QUIT, 0, 0)) {
                LogManager.getLogger("Actinium/Vulkan").error("Could not wake the presentation window thread");
            }
        }
        return User32.DefWindowProc(hwnd, message, wParam, lParam);
    }

    private static void awaitOnParent(CompletableFuture<Void> result) {
        // CreateWindowEx and DestroyWindow can send messages to the parent. Leave queued input for SDL.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            MSG message = MSG.malloc(stack);
            while (!result.isDone()) {
                User32.PeekMessage(message, 0, 0, 0, User32.PM_QS_SENDMESSAGE | User32.PM_NOREMOVE);
                LockSupport.parkNanos(100_000);
            }
        }
        result.join();
    }

    @Override
    public long hwnd() {
        long current = handle;
        if (current == 0) throw new IllegalStateException("The Vulkan presentation window has closed");
        return current;
    }

    @Override
    public long hinstance() {
        hwnd();
        return instance;
    }

    @Override
    public void resize(RenderSize size) {
        Objects.requireNonNull(size, "size");
        long hwnd = hwnd();
        if (this.size.equals(size)) return;
        parentThread.accept(() -> position(hwnd, size, User32.SWP_NOZORDER));
        this.size = size;
    }

    @Override
    public void visible(boolean shown) {
        long hwnd = hwnd();
        if (visible == shown) return;
        parentThread.accept(() -> position(hwnd, size,
            User32.SWP_NOSIZE | (shown ? User32.SWP_SHOWWINDOW : User32.SWP_HIDEWINDOW)));
        visible = shown;
    }

    private static void position(long hwnd, RenderSize size, int flags) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer error = stack.callocInt(1);
            if (!User32.SetWindowPos(error, hwnd, User32.HWND_TOP, 0, 0, size.width(), size.height(),
                flags | User32.SWP_NOACTIVATE | User32.SWP_NOMOVE)) throw failure("SetWindowPos", error);
        }
    }

    @Override
    public void close() {
        if (stopped.isDone()) {
            stopped.join();
            return;
        }
        parentThread.accept(() -> {
            long hwnd = handle;
            if (hwnd != 0) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    IntBuffer error = stack.callocInt(1);
                    closing = true;
                    if (!User32.PostMessage(error, hwnd, User32.WM_APP, 0, 0) && handle != 0) {
                        throw failure("PostMessage", error);
                    }
                }
            }
            awaitOnParent(stopped);
        });
    }

    private static IllegalStateException failure(String operation, IntBuffer error) {
        return new IllegalStateException(operation + " failed with Win32 error " + error.get(0));
    }
}
