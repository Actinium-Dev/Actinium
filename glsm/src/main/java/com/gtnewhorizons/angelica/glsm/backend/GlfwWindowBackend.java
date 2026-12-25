package com.gtnewhorizons.angelica.glsm.backend;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;
import org.lwjgl.system.Platform;

import java.util.List;

/** GLFW window operations used by the existing LWJGL runtime. */
public final class GlfwWindowBackend implements WindowBackend {
    private final WindowEventQueue events = new WindowEventQueue();

    // Resolve only while GLFW is initialized. Older bindings have no platform query.
    private static final class NativePlatform {
        static final boolean WIN32 = win32();

        private static boolean win32() {
            if (Platform.get() != Platform.WINDOWS) return false;
            try {
                return GLFW.glfwGetPlatform() == GLFW.GLFW_PLATFORM_WIN32;
            } catch (NoSuchMethodError unavailable) {
                return false;
            }
        }
    }

    @Override
    public long currentContextHandle() {
        return GLFW.glfwGetCurrentContext();
    }

    @Override
    public boolean supportsFileDrop() {
        return true;
    }

    @Override
    public void startFileDrop() {
        GlfwFileDropWatcher.start();
    }

    @Override
    public void stopFileDrop() {
        GlfwFileDropWatcher.stop();
    }

    @Override
    public List<String> pollDroppedFiles() {
        return GlfwFileDropWatcher.pollDroppedFiles();
    }

    @Override
    public void setExclusiveFullscreen(boolean fullscreen) {
        Display.setFullscreen(fullscreen);
    }

    @Override
    public void setSwapInterval(boolean vsync) {
        GLFW.glfwSwapInterval(vsync ? 1 : 0);
    }

    @Override
    public long refreshPeriodNanos() {
        final long window = Display.getWindow();
        if (window == 0L) return 0L;
        long monitor = GLFW.glfwGetWindowMonitor(window);
        if (monitor == 0L) monitor = GLFW.glfwGetPrimaryMonitor();
        if (monitor == 0L) return 0L;
        final GLFWVidMode mode = GLFW.glfwGetVideoMode(monitor);
        return mode == null ? 0L : RenderBackend.periodFromIntegerHz(mode.refreshRate());
    }

    @Override
    public void pumpMessages() {
        events.clear();
        Display.processMessages();
    }

    @Override
    public void beforePresent(boolean processMessages) {
        events.clear();
        if (!processMessages) return;
        Display.processMessages();
        if (activeGameWindow() && NativePlatform.WIN32) {
            events.record(Display.getWindow(), Display.getWidth(), Display.getHeight(), System.nanoTime());
        }
    }

    private static boolean activeGameWindow() {
        return Display.getWindow() != 0L && Display.isActive() && Display.isVisible()
                && Mouse.isGrabbed() && !Display.wasResized();
    }

    @Override
    public void pumpAfterPresent() {
        // PeekMessage can dispatch sent messages synchronously. Recheck focus and size after the peek.
        if (events.take(System.nanoTime()) && activeGameWindow() && WindowEventQueue.empty()
                && events.withinGap(System.nanoTime()) && activeGameWindow()
                && events.matches(Display.getWindow(), Display.getWidth(), Display.getHeight())) {
            Keyboard.poll();
            Mouse.poll();
            return;
        }
        Display.processMessages();
    }
}
