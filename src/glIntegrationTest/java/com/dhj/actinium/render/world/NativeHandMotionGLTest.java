package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.world.WorldFramebufferGLTest.NativeTarget;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumHand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeHandMotionGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize SIZE = new RenderSize(8, 8);

    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("NativeHandMotionGLTest");
    }

    @BeforeEach
    void prepareInputs() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        RenderWorldRecursionGuard.enter();
    }

    @AfterEach
    void cleanUp() {
        RenderWorldRecursionGuard.exit();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMDepthStencilAlpha.glClearDepth(1);
        GLSMRasterizer.disableScissorTest();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void preservesNativeDepthAndMotionWhileWorldCaptureWaitsForSwap() {
        int motion;
        int mask;
        int depth;
        try (NativeTarget main = new NativeTarget(SIZE); var world = new DynamicMotion();
             var hands = new NativeHandMotion()) {
            world.begin(true);
            DynamicMotion.endObject(DynamicMotion.beginNativeHand(EnumHand.MAIN_HAND));
            world.finishCapture();
            hands.begin(true);
            drawHand(main, -0.25f);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            hands.finish(main);
            assertEquals(main.framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL13.GL_TEXTURE3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertEquals(Coverage.DYNAMIC_OBJECTS, hands.vectors().coverage());
            motion = hands.vectors().texture();
            mask = hands.vectors().coverageMaskTexture();
            depth = hands.depthTexture();
            clearDepth(main);
            assertEquals(0.5f, red(depth, SIZE).get(3 * SIZE.width() + 3), 1.0e-6f);
            assertEquals(1f, red(mask, SIZE).get(3 * SIZE.width() + 3));
            assertEquals(0f, red(mask, SIZE).get(0));
            assertEquals(0f, red(motion, SIZE).get(3 * SIZE.width() + 3));
            world.commit();
            hands.commit();
            assertNull(hands.vectors());

            world.begin(false);
            world.finishCapture();
            hands.begin(false);
            drawHand(main, 0);
            hands.finish(main);
            assertEquals(motion, hands.vectors().texture());
            FloatBuffer vectors = read(motion, SIZE, GL30.GL_RG, 2);
            int center = (3 * SIZE.width() + 3) * 2;
            assertEquals(-1f, vectors.get(center), 0.001f);
            assertEquals(0f, vectors.get(center + 1), 0.001f);
            assertEquals(0f, vectors.get(0));
            assertEquals(1f, red(depth, SIZE).get(0));
            world.commit();
            hands.commit();

            hands.begin(false);
            clearDepth(main);
            hands.finish(main);
            assertEquals(0f, red(mask, SIZE).get(center / 2));
            assertEquals(0f, red(motion, SIZE).get(center / 2));
            hands.commit();
        }
        int probe = GLSMTextures.glGenTextures();
        try {
            assertFalse(GL11.glIsTexture(motion));
            assertFalse(GL11.glIsTexture(mask));
            assertFalse(GL11.glIsTexture(depth));
        } finally {
            GLSMTextures.glDeleteTextures(probe);
        }
    }

    @Test
    void resizeAndAbortedDrawDiscardPreviousHandPositions() {
        try (NativeTarget main = new NativeTarget(SIZE); var hands = new NativeHandMotion()) {
            hands.begin(true);
            drawHand(main, -0.25f);
            hands.finish(main);
            hands.commit();

            RenderSize larger = new RenderSize(12, 8);
            main.rebuild(larger);
            hands.begin(false);
            drawHand(main, 0);
            hands.finish(main);
            assertEquals(larger, hands.vectors().size());
            int sample = 3 * larger.width() + 5;
            assertEquals(1f, red(hands.vectors().coverageMaskTexture(), larger).get(sample));
            assertEquals(0f, red(hands.vectors().texture(), larger).get(sample));
            hands.commit();

            hands.begin(false);
            drawHand(main, -0.25f);
            hands.reset();
            assertNull(hands.vectors());
            assertEquals(0, hands.depthTexture());
            assertThrows(IllegalStateException.class, hands::commit);
            hands.begin(false);
            drawHand(main, 0.25f);
            hands.finish(main);
            assertEquals(0f, red(hands.vectors().texture(), larger).get(sample));
            hands.commit();
        }
    }

    private static void clearDepth(NativeTarget main) {
        WorldFramebuffer.bindNative(main, true);
        GLSMRasterizer.disableScissorTest();
        GLSMDepthStencilAlpha.glClearDepth(1);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static void drawHand(NativeTarget main, float offset) {
        clearDepth(main);
        GLSMRasterizer.enableScissorTest();
        GLSMRasterizer.glScissor(main.framebufferWidth / 4, main.framebufferHeight / 4,
            main.framebufferWidth / 2, main.framebufferHeight / 2);
        GLSMDepthStencilAlpha.glClearDepth(0.5);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMRasterizer.disableScissorTest();
        int hand = DynamicMotion.beginNativeHand(EnumHand.MAIN_HAND);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glTranslatef(offset, 0, 0);
            var vertices = new BufferBuilder(128);
            vertices.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
            vertices.pos(-0.5, -0.5, 0).endVertex();
            vertices.pos(0.5, -0.5, 0).endVertex();
            vertices.pos(0.5, 0.5, 0).endVertex();
            vertices.pos(-0.5, 0.5, 0).endVertex();
            DynamicMotion.vertices(vertices, 0);
            vertices.finishDrawing();
            vertices.reset();
        } finally {
            GLSMMatrices.glPopMatrix();
            DynamicMotion.endObject(hand);
        }
    }

    private static FloatBuffer red(int texture, RenderSize size) {
        return read(texture, size, GL11.GL_RED, 1);
    }

    private static FloatBuffer read(int texture, RenderSize size, int format, int channels) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        var values = BufferUtils.createFloatBuffer(size.width() * size.height() * channels);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, format, GL11.GL_FLOAT, values);
        return values;
    }
}
