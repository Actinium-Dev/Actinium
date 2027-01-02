package com.gtnewhorizons.angelica.gpu.display;

import org.lwjgl.MainThread;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDL_DisplayMode;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;
import java.util.concurrent.TimeUnit;

/** Samples window size, visibility and refresh rate on the thread that owns SDL. */
public final class SdlWindowState implements AutoCloseable {

    private static final long READ_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(16);
    private static final long INVISIBLE_FLAGS = SDLVideo.SDL_WINDOW_HIDDEN | SDLVideo.SDL_WINDOW_MINIMIZED | SDLVideo.SDL_WINDOW_OCCLUDED;

    public volatile int width;
    public volatile int height;
    public volatile int refreshHz;
    public volatile boolean visible;

    private final long window;
    private volatile boolean closed;
    private final Runnable readTask = this::read;
    private long lastReadNanos = System.nanoTime() - READ_INTERVAL_NANOS;

    public SdlWindowState(long window) {
        this.window = window;
        MainThread.runOnMainThread(readTask);
    }

    public void poll() {
        final long now = System.nanoTime();
        if (now - lastReadNanos < READ_INTERVAL_NANOS) return;
        lastReadNanos = now;
        if (MainThread.isMainThread()) read();
        else MainThread.post(readTask);
    }

    @Override
    public void close() {
        closed = true;
    }

    private void read() {
        if (closed) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer pixelWidth = stack.callocInt(1);
            final IntBuffer pixelHeight = stack.callocInt(1);
            visible = SDLVideo.SDL_GetWindowSizeInPixels(window, pixelWidth, pixelHeight) && (SDLVideo.SDL_GetWindowFlags(window) & INVISIBLE_FLAGS) == 0L;
            width = pixelWidth.get(0);
            height = pixelHeight.get(0);
        }
        final long mode = SDLVideo.nSDL_GetCurrentDisplayMode(SDLVideo.SDL_GetDisplayForWindow(window));
        refreshHz = mode == MemoryUtil.NULL ? 0 : Math.round(SDL_DisplayMode.nrefresh_rate(mode));
    }
}
