package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.gpu.display.DisplayBridge;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;
import net.minecraftforge.common.ForgeEarlyConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.opengl.SharedDrawable;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class OutlandsWindowGpuTest {
    @Test
    void switchesSharedContextsAndPresentsOnAnOutlandsWindow() {
        CompletableFuture.runAsync(OutlandsWindowGpuTest::exerciseWindow,
                task -> MainThreadExecutor.start("Vulkan test client", task)).join();
    }

    private static void exerciseWindow() {
        ClientRenderThread.bind(Thread.currentThread());
        ForgeEarlyConfig.windowStartIconified = true;
        VulkanStart start = new VulkanStart();
        assertTrue(start.probe(), start::problem);
        try {
            start.register();
            assertTrue(start.isSelected());
            Display.setDisplayMode(new DisplayMode(64, 64));
            Display.create(new PixelFormat());
            assertTrue(start.isActive());
            assertEquals(0L, SDLVideo.SDL_GL_GetCurrentContext());
            assertInstanceOf(VulkanRenderBackend.class, BackendManager.RENDER_BACKEND);
            GLStateManager.initialize(GLSMInitConfig.builder().displaySize(Display.getWidth(), Display.getHeight()).build());
            assertNotNull(GLSMHooks.postTransformProcessor);
            exerciseSharedContext();
            BackendManager.RENDER_BACKEND.onFrameBegin();
            GLStateManager.glClearColor(1.0f, 0.0f, 0.0f, 1.0f);
            GLStateManager.glClear(GL11.GL_COLOR_BUFFER_BIT);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer pixel = stack.malloc(4);
                GLStateManager.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(255, Byte.toUnsignedInt(pixel.get(0)));
                assertEquals(0, Byte.toUnsignedInt(pixel.get(1)));
                assertEquals(0, Byte.toUnsignedInt(pixel.get(2)));
            }
            drawScissoredTriangle();
            BackendManager.RENDER_BACKEND.onFrameEnd();
            BackendManager.RENDER_BACKEND.awaitPresent();
        } catch (LWJGLException failure) {
            throw new AssertionError(failure);
        } finally {
            if (Display.isCreated()) Display.destroy();
            else start.close();
        }
        assertFalse(start.isActive());
        start.close();
        assertNull(GLSMHooks.postTransformProcessor);
    }

    private static void drawScissoredTriangle() {
        final int program = GLStateManager.glCreateProgram();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            attach(program, GL20.GL_VERTEX_SHADER, """
                    #version 450 core
                    void main() {
                        vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                        gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                    }
                    """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                    #version 450 core
                    uniform vec4 tint;
                    layout(location = 0) out vec4 color;
                    void main() { color = tint; }
                    """);
            GLStateManager.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GLStateManager.glGetProgrami(program, GL20.GL_LINK_STATUS),
                    () -> GLStateManager.glGetProgramInfoLog(program));
            GLStateManager.glUseProgram(program);
            GLStateManager.glUniform4f(GLStateManager.glGetUniformLocation(program, "tint"), 0, 1, 0, 1);
            GLStateManager.glViewport(0, 0, 16, 16);
            GLStateManager.glEnable(GL11.GL_SCISSOR_TEST);
            GLStateManager.glScissor(4, 4, 8, 8);
            GLStateManager.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GLStateManager.glDisable(GL11.GL_SCISSOR_TEST);
            ByteBuffer pixels = stack.malloc(16 * 16 * 4);
            GLStateManager.glReadPixels(0, 0, 16, 16, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    int offset = (y * 16 + x) * 4;
                    boolean painted = x >= 4 && x < 12 && y >= 4 && y < 12;
                    assertEquals(painted ? 0 : 255, Byte.toUnsignedInt(pixels.get(offset)));
                    assertEquals(painted ? 255 : 0, Byte.toUnsignedInt(pixels.get(offset + 1)));
                }
            }
        } finally {
            GLStateManager.glUseProgram(0);
            GLStateManager.glDeleteProgram(program);
        }
    }

    private static void attach(int program, int type, String source) {
        int shader = GLStateManager.glCreateShader(type);
        try {
            GLStateManager.glShaderSource(shader, source);
            GLStateManager.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GLStateManager.glGetShaderi(shader, GL20.GL_COMPILE_STATUS),
                    () -> GLStateManager.glGetShaderInfoLog(shader));
            GLStateManager.glAttachShader(program, shader);
        } finally {
            GLStateManager.glDeleteShader(shader);
        }
    }

    private static void exerciseSharedContext() throws LWJGLException {
        Drawable display = Display.getDrawable();
        assertTrue(DisplayBridge.isCurrent(display));
        SharedDrawable shared = new SharedDrawable(display);
        DisplayBridge.releaseContext(display);
        DisplayBridge.makeCurrent(shared);
        assertTrue(DisplayBridge.isCurrent(shared));
        assertFalse(DisplayBridge.isCurrent(display));
        DisplayBridge.destroySharedDrawable(shared);
        assertThrows(IllegalStateException.class, () -> DisplayBridge.makeCurrent(shared));
        DisplayBridge.makeCurrent(display);
        assertTrue(DisplayBridge.isCurrent(display));
    }
}
