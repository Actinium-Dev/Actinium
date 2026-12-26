package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.sdl.SDLInit;

import static org.junit.jupiter.api.Assertions.assertSame;

/** Each device test class owns the backend selected for its test JVM. */
@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class SdlDeviceFixture {
    SDLGPURenderBackend backend;
    private ContextCapabilities previousCapabilities;

    @BeforeAll
    void startDevice() {
        SdlTestDevice.create();
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        backend = new SDLGPURenderBackend() {
            @Override public boolean isAvailable() { return true; }
        };
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        backend.onPostWindowCreate(0);
        // The offscreen device skips GLSM preInit. Indexed buffer queries must not probe a native GL context.
        previousCapabilities = GLStateManager.capabilities;
        GLStateManager.capabilities = new ContextCapabilities(SDLGPURenderBackend.advertisedCapabilities());
        backend.init();
    }

    @AfterAll
    void stopDevice() {
        try {
            if (backend != null) backend.shutdown();
        } finally {
            if (backend != null) GLStateManager.capabilities = previousCapabilities;
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }
}
