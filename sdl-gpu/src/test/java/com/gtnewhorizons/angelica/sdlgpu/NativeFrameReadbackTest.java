package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.lwjgl.sdl.SDLVideo.SDL_CreateWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_DestroyWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_WINDOW_HIDDEN;

class NativeFrameReadbackTest extends MipSamplingFixture {
    private long window;

    @Override
    @BeforeAll
    void startDevice() {
        SdlTestDevice.create();
        window = SDL_CreateWindow("Frame readback", 64, 64, SDL_WINDOW_HIDDEN);
        assertNotEquals(0L, window, SDLError::SDL_GetError);
        SDLGPUGate.device().claimWindow(window);
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        backend = new SDLGPURenderBackend() {
            @Override public boolean isAvailable() { return true; }
        };
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        backend.onPostWindowCreate(window);
        backend.init();
    }

    @Override
    @AfterAll
    void stopDevice() {
        try {
            if (backend != null) backend.shutdown();
        } finally {
            if (window != 0) SDL_DestroyWindow(window);
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readsPreserveColorUntilAnExplicitClear(boolean defaultFramebuffer) {
        if (defaultFramebuffer) backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        else colorTarget();

        backend.clearColor(1, 0, 0, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.clearColor(0, 1, 0, 1);
        assertRow(1, 1);
        assertRow(1, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        assertRow(0, 0);
    }

    @Test
    void resumingDrawingAfterReadbackPreservesTheRestOfTheBlit() {
        colorTarget();
        backend.clearColor(1, 0, 0, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.clearColor(0, 0, 0, 1);
        backend.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        backend.blitFramebuffer(0, 0, 2, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        assertRow(1, 1);

        sampledProgram(Stage.FRAGMENT, "", "vec4(0.5, 0, 0, 1)");
        backend.viewport(1, 0, 1, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertRow(1, .5f);
    }

    private void assertRow(float left, float right) {
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(left, pixels.get(0), 1f / 255, "left pixel");
        assertEquals(right, pixels.get(4), 1f / 255, "right pixel");
    }
}
