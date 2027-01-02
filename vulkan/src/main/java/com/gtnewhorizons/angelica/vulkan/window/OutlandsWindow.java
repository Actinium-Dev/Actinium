package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.vulkan.gl.GameWindow;
import org.lwjgl.MainThread;
import org.lwjgl.opengl.Display;

import java.util.concurrent.Executor;

/** Outlands supplies framebuffer pixel dimensions and marshals SDL events to the first thread. */
final class OutlandsWindow implements GameWindow {
    @Override public int width() { return Display.getWidth(); }
    @Override public int height() { return Display.getHeight(); }
    @Override public Object drawable() { return Display.getDrawable(); }
    @Override public void pumpMessages() { Display.processMessages(); }

    @Override
    public Executor thread() {
        return command -> {
            if (MainThread.isMainThread()) command.run();
            else MainThread.post(command);
        };
    }
}
