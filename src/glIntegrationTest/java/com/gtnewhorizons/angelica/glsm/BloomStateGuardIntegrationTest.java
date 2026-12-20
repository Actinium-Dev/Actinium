package com.gtnewhorizons.angelica.glsm;

import com.dhj.actinium.compat.lumenized.BloomStateGuard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BloomStateGuardIntegrationTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest(name = "bypass={0}, draw={1}, read={2}")
    @CsvSource({
        "false, 1, 2", "false, 0, 1", "false, 1, 0", "false, 1, 1", "false, 0, 0",
        "true, 1, 2", "true, 0, 1", "true, 1, 0", "true, 1, 1", "true, 0, 0"
    })
    void restoresTheCallersDrawAndReadBindings(boolean bypass, int drawIndex, int readIndex) {
        final boolean previousBypass = GLStateManager.BYPASS_CACHE;
        final int previousDraw = GLSMFramebuffer.getDrawFramebuffer();
        final int previousRead = GLSMFramebuffer.getReadFramebuffer();
        // Index zero denotes the display, while the other indices refer to distinct driver objects.
        final int[] targets = {0, GLSMFramebuffer.glGenFramebuffers(), GLSMFramebuffer.glGenFramebuffers()};
        final int bloom = GLSMFramebuffer.glGenFramebuffers();
        try {
            GLStateManager.BYPASS_CACHE = bypass;
            final int draw = targets[drawIndex];
            final int read = targets[readIndex];
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            assertBindings(draw, read);
            BloomStateGuard.push();
            try {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloom);
                assertBindings(bloom, bloom);
            } finally {
                BloomStateGuard.pop();
            }
            assertBindings(draw, read);
        } finally {
            GLStateManager.BYPASS_CACHE = previousBypass;
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
            GLSMFramebuffer.glDeleteFramebuffers(bloom);
            GLSMFramebuffer.glDeleteFramebuffers(targets[1]);
            GLSMFramebuffer.glDeleteFramebuffers(targets[2]);
        }
    }

    private static void assertBindings(int draw, int read) {
        assertEquals(draw, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), "driver draw target");
        assertEquals(read, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), "driver read target");
        assertEquals(draw, GLSMFramebuffer.getDrawFramebuffer(), "GLSM draw target");
        assertEquals(read, GLSMFramebuffer.getReadFramebuffer(), "GLSM read target");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void restoresTextureStateAboveTheVanillaLightmapUnit() {
        final int initialUnit = GLStateManager.getActiveTextureUnit();
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        final int previousBinding = GLStateManager.getBoundTextureForServerState();
        final boolean previousEnabled = GLSMEnable.glIsEnabled(GL11.GL_TEXTURE_2D);
        try {
            GLStateManager.bindTexture(texture);
            GLStateManager.disableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            BloomStateGuard.push();
            try {
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
                GLStateManager.bindTexture(0);
                GLStateManager.enableTexture();
            } finally {
                BloomStateGuard.pop();
            }
            assertEquals(GL13.GL_TEXTURE1, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(1, GLStateManager.getActiveTextureUnit());
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(texture, GLStateManager.getBoundTextureForServerState());
            assertFalse(GLSMEnable.glIsEnabled(GL11.GL_TEXTURE_2D));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
            GLStateManager.bindTexture(previousBinding);
            if (previousEnabled) GLStateManager.enableTexture();
            else GLStateManager.disableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + initialUnit);
            GLSMTextures.glDeleteTextures(texture);
        }
    }
}
