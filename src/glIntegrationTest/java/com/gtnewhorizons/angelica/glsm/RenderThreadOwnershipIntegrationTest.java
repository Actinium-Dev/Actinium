package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CreateContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_DestroyContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_MakeCurrent;

class RenderThreadOwnershipIntegrationTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static final Object DISPLAY_TOKEN = new Object();

    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
    }

    @Test
    void initializationAdoptsTheCallingThreadsContextAndPreservesDrawableSwitches() {
        activateDisplay();
        final Thread owner = Thread.currentThread();
        final GLContextState display = GLStateManager.ctx();
        final long auxiliary = SDL_GL_CreateContext(window);
        assertNotEquals(MemoryUtilities.NULL, auxiliary);
        final Object auxiliaryToken = new Object();
        try {
            ClientRenderThread.bind(new Thread("window-bootstrap"));
            assertTrue(SDL_GL_MakeCurrent(window, auxiliary));
            GL.createCapabilities();
            GLStateManager.bindDrawableContext(auxiliaryToken, auxiliary);
            final GLContextState active = GLStateManager.ctx();
            assertNotSame(display, active);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(2, 3, 4);
            GLSMCurrentAttribs.glColor4f(0.25f, 0.5f, 0.75f, 1);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            final Matrix4f matrix = new Matrix4f(GLSMMatrices.getModelViewMatrix());

            GLStateManager.registerClientRenderThread();

            assertSame(owner, GLStateManager.getMainThread());
            assertTrue(GLStateManager.isMainThread());
            assertSame(active, GLStateManager.ctx());
            assertSame(active.color, GLSMCurrentAttribs.getColor());
            assertEquals(0.25f, GLSMCurrentAttribs.getColor().getRed());
            assertEquals(matrix, GLSMMatrices.getModelViewMatrix());
            assertEquals(1, GLSMTextures.getActiveTextureUnit());
            GLStateManager.requireContext("owner registration test");

            activateDisplay();
            assertSame(display, GLStateManager.ctx());
            assertSame(owner, GLStateManager.getMainThread());
            assertTrue(SDL_GL_MakeCurrent(window, auxiliary));
            GL.createCapabilities();
            GLStateManager.bindDrawableContext(auxiliaryToken, auxiliary);
            assertSame(active, GLStateManager.ctx());
            assertEquals(matrix, GLSMMatrices.getModelViewMatrix());
            assertEquals(1, GLSMTextures.getActiveTextureUnit());
        } finally {
            ClientRenderThread.bind(owner);
            activateDisplay();
            GLStateManager.retireDrawableContext(auxiliaryToken);
            assertTrue(SDL_GL_DestroyContext(auxiliary));
        }
    }

    @Test
    void splashDisplayBindingKeepsTheRegisteredClientOwner() throws Exception {
        activateDisplay();
        final Thread owner = GLStateManager.getMainThread();
        final GLContextState display = GLStateManager.ctx();
        releaseContext();
        try (var splash = Executors.newSingleThreadExecutor()) {
            splash.submit(() -> {
                try {
                    activateDisplay();
                    assertSame(owner, GLStateManager.getMainThread());
                    assertFalse(GLStateManager.isMainThread());
                    assertSame(display, GLStateManager.ctx());
                } finally {
                    releaseContext();
                }
            }).get(10, TimeUnit.SECONDS);
        } finally {
            activateDisplay();
        }
        assertSame(owner, GLStateManager.getMainThread());
        assertTrue(GLStateManager.isMainThread());
        assertSame(display, GLStateManager.ctx());
    }

    private static void activateDisplay() {
        assertTrue(SDL_GL_MakeCurrent(window, context));
        GL.createCapabilities();
        GLStateManager.bindDisplayContext(DISPLAY_TOKEN, context);
    }

    private static void releaseContext() {
        assertTrue(SDL_GL_MakeCurrent(window, MemoryUtilities.NULL));
        GL.setCapabilities(null);
        GLStateManager.releaseBoundContext();
    }
}
