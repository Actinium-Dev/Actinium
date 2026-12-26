package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class NativeTextureBindingIntegrationTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @Test
    void nativeDsaFlushesLiveDrawBeforeChangingTextureOnUnitZero() {
        final var caps = GL.getCapabilities();
        assumeTrue(caps.OpenGL45 || caps.GL_ARB_direct_state_access);
        assumeTrue(!GLStateManager.BYPASS_CACHE);
        GLStateManager.bindDisplayContext(this, context);
        installDefaultGlsmConfig();
        GLStateManager.registerClientRenderThread();
        GLStateManager.preInit(WINDOW_WIDTH, WINDOW_HEIGHT);
        RenderSystem.initRenderer();
        GLStateManager.markSplashComplete("native DSA texture binding");
        assumeTrue(RenderSystem.supportsNativeTextureUnitBinding());

        final Runnable previousLiveDraw = BatchStateGuard.liveDraw;
        final int previousUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        final int previousBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        final int[] textures = new int[2];
        try {
            GLSMTextures.glGenTextures(textures);
            final int textureA = textures[0];
            final int textureB = textures[1];
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, textureB);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, textureA);

            final List<Integer> liveBindings = new ArrayList<>();
            BatchStateGuard.liveDraw = () -> liveBindings.add(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            RenderSystem.bindTextureToUnit(0, textureB);
            assertEquals(List.of(textureA), liveBindings);
            assertEquals(textureB, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(textureB, GLSMTextures.getBoundTextureForServerState());

            RenderSystem.bindTextureToUnit(0, textureB);
            assertEquals(List.of(textureA), liveBindings);
        } finally {
            BatchStateGuard.liveDraw = previousLiveDraw;
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousBinding);
            GLSMTextures.glActiveTexture(previousUnit);
            GLSMTextures.glDeleteTextures(textures);
        }
    }
}
