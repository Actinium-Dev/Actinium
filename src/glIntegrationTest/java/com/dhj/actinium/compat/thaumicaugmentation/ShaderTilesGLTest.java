package com.dhj.actinium.compat.thaumicaugmentation;

import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderTilesGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void drawsTheSharedQueueOnceAfterTheMainOpaquePass() {
        AtomicInteger submissions = new AtomicInteger();
        IntConsumer draw = pass -> {
            assertEquals(0, pass);
            assertTrue(GLStateManager.isForeignDraw());
            submissions.incrementAndGet();
        };
        assertTrue(ShaderTiles.enqueue(false, draw));
        assertTrue(ShaderTiles.enqueue(false, draw));
        assertFalse(ShaderTiles.enqueue(true, pass -> { throw new AssertionError("Shadow tile queued"); }));
        ShaderTiles.finishBlockEntityPass(0, true);
        ShaderTiles.finishBlockEntityPass(1, false);
        assertEquals(0, submissions.get());
        ShaderTiles.finishBlockEntityPass(0, false);
        ShaderTiles.finishBlockEntityPass(0, false);
        assertEquals(1, submissions.get());
    }

    @Test
    void restoresWorldStateAfterAFailedTileDraw() {
        GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        try {
            ShaderTiles.enqueue(false, pass -> {
                assertEquals(0, GLSMTextures.getActiveTextureUnit());
                GLSMEnable.glEnable(GL11.GL_CULL_FACE);
                throw new IllegalStateException("Tile draw failed");
            });
            assertThrows(IllegalStateException.class, () -> ShaderTiles.finishBlockEntityPass(0, false));
            assertFalse(GLStateManager.isForeignDraw());
            assertFalse(GL11.glIsEnabled(GL11.GL_CULL_FACE));
            assertEquals(GL13.GL_TEXTURE1, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            ShaderTiles.finishBlockEntityPass(0, false);
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        }
    }
}
