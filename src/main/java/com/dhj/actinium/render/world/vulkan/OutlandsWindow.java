package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.backend.SdlWindowBackend;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import org.lwjgl.MainThread;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayEvents;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import static org.lwjgl.sdl.SDLInit.SDL_IsMainThread;

/** Isolates Outlands callbacks from hosts without SDL. */
final class OutlandsWindow {
    private static final AtomicReference<Runnable> CLOSING = new AtomicReference<>();

    static {
        // Outlands keeps display listeners for the process lifetime.
        DisplayEvents.addPreWindowDestroyListener(context -> beforeDestroy());
    }

    private OutlandsWindow() {}

    static VulkanWindow open(RenderSize size) {
        if (!(WindowBackends.get() instanceof SdlWindowBackend)) {
            throw new UnsupportedOperationException("Vulkan presentation requires an SDL display");
        }
        return MainThread.runOnMainThread(() -> open(Display.getWindow(), size));
    }

    static VulkanWindow open(long sdlParent, RenderSize size) {
        if (!SDL_IsMainThread()) throw new IllegalStateException("SDL parent access needs the video thread");
        return VulkanWindowImpl.open(sdlParent, size, MainThread.isMainThread() ? MainThread::runOnMainThread : Runnable::run);
    }

    static void beforeDestroy() {
        Runnable callback = CLOSING.getAndSet(null);
        if (callback != null) callback.run();
    }

    static Runnable onClosing(Runnable callback) {
        Objects.requireNonNull(callback, "callback");
        Runnable registration = callback::run;
        if (!CLOSING.compareAndSet(null, registration)) {
            throw new IllegalStateException("A Vulkan presentation session already owns the display");
        }
        return () -> CLOSING.compareAndSet(registration, null);
    }
}
