package com.dhj.actinium.render.fps;

import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldFrameCacheGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        initializeDisplaySupport();
        installDefaultGlsmConfig();
    }

    @Test
    void restoresBothHalvesOfTheWorldAcrossRepeatedGuiFrames() {
        try (WorldFrameCache cache = new WorldFrameCache(WINDOW_WIDTH, WINDOW_HEIGHT)) {
            GL11.glClearColor(0, 0, 1, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT / 2);
            GL11.glClearColor(1, 0, 0, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            ByteBuffer expected = pixels();
            cache.capture(0);
            for (int frame = 0; frame < 2; frame++) {
                GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
                GL11.glClearColor(0, 1, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
                cache.restore(0);
                assertEquals(expected, pixels());
                assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            }
        } finally {
            GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
        }
    }

    private static ByteBuffer pixels() {
        ByteBuffer rgba = BufferUtils.createByteBuffer(WINDOW_WIDTH * WINDOW_HEIGHT * 4);
        GL11.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
        return rgba;
    }
}
