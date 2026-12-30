package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL41;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class IndexedRasterStateIntegrationTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void enableStateCaching() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("IndexedRasterStateIntegrationTest");
    }

    @Test
    void restoresIndexedBlendAndColorWritesAfterGlobalChanges() {
        assumeTrue(GL.getCapabilities().OpenGL40);
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
            GLSMBlend.disableBlend();
            GLSMBlend.glColorMaski(1, false, true, false, true);
            GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_SUBTRACT, GL14.GL_MAX);
            GLSMEnable.glEnablei(GL11.GL_BLEND, 1);

            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
            try {
                GLSMBlend.glColorMask(true, true, true, true);
                GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
                GLSMBlend.disableBlend();
                assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
                assertEquals(GL14.GL_FUNC_ADD, GL30.glGetIntegeri(GL14.GL_BLEND_EQUATION, 1));
            } finally {
                GLSMAttribStack.glPopAttrib();
            }

            final ByteBuffer masks = BufferUtils.createByteBuffer(6);
            masks.position(1);
            masks.put(5, (byte) 7);
            GLSMQueries.glGetBooleani_v(GL11.GL_COLOR_WRITEMASK, 1, masks);
            assertEquals(1, masks.position());
            assertEquals(7, masks.get(5));
            final byte[] mask = new byte[4];
            masks.get(1, mask);
            assertArrayEquals(new byte[] {0, 1, 0, 1}, mask);
            GL30.glGetBooleani_v(GL11.GL_COLOR_WRITEMASK, 1, masks);
            masks.get(1, mask);
            assertArrayEquals(new byte[] {0, 1, 0, 1}, mask);
            assertTrue(GLSMEnable.glIsEnabledi(GL11.GL_BLEND, 1));
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
            assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
            assertEquals(GL14.GL_FUNC_SUBTRACT, GLSMQueries.glGetIntegeri(GL14.GL_BLEND_EQUATION, 1));
            assertEquals(GL14.GL_MAX, GL30.glGetIntegeri(GL20.GL_BLEND_EQUATION_ALPHA, 1));
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    @Test
    void restoresFractionalViewportScissorAndDepthPerIndex() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        GLSMAttribStack.glPushAttrib(GL11.GL_VIEWPORT_BIT | GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.glViewport(0, 0, 48, 48);
            GLSMRasterizer.glViewportArrayv(0, new float[] {1.25f, 2.5f, 18f, 20f, 3.75f, 4.5f, 30f, 32f});
            GLSMRasterizer.glScissorArrayv(0, new int[] {0, 0, 16, 16, 4, 5, 14, 17});
            GLSMDepthStencilAlpha.glDepthRangeArrayv(0, new double[] {0.25, 0.5, 0.125, 0.75});
            GLSMRasterizer.disableScissorTest();
            GLSMEnable.glEnablei(GL11.GL_SCISSOR_TEST, 1);

            GLSMAttribStack.glPushAttrib(GL11.GL_VIEWPORT_BIT | GL11.GL_SCISSOR_BIT);
            try {
                GLSMRasterizer.glViewport(0, 0, 8, 8);
                GLSMRasterizer.glScissor(0, 0, 8, 8);
                GLSMDepthStencilAlpha.glDepthRange(0, 1);
                GLSMRasterizer.disableScissorTest();
            } finally {
                GLSMAttribStack.glPopAttrib();
            }

            final FloatBuffer viewport = BufferUtils.createFloatBuffer(4);
            final DoubleBuffer depth = BufferUtils.createDoubleBuffer(2);
            final IntBuffer scissor = BufferUtils.createIntBuffer(4);
            final float[] cachedViewport = new float[4];
            final double[] cachedDepth = new double[2];
            final int[] cachedScissor = new int[4];
            GLSMQueries.glGetFloati_v(GL11.GL_VIEWPORT, 1, cachedViewport);
            GLSMQueries.glGetDoublei_v(GL11.GL_DEPTH_RANGE, 1, cachedDepth);
            GLSMQueries.glGetIntegeri_v(GL11.GL_SCISSOR_BOX, 1, cachedScissor);
            assertArrayEquals(new float[] {3.75f, 4.5f, 30, 32}, cachedViewport);
            assertArrayEquals(new double[] {0.125, 0.75}, cachedDepth);
            assertArrayEquals(new int[] {4, 5, 14, 17}, cachedScissor);
            GL41.glGetFloati_v(GL11.GL_VIEWPORT, 1, viewport);
            GL41.glGetDoublei_v(GL11.GL_DEPTH_RANGE, 1, depth);
            GL30.glGetIntegeri_v(GL11.GL_SCISSOR_BOX, 1, scissor);
            final float[] driverViewport = new float[4];
            final double[] driverDepth = new double[2];
            final int[] driverScissor = new int[4];
            viewport.get(0, driverViewport);
            depth.get(0, driverDepth);
            scissor.get(0, driverScissor);
            assertArrayEquals(cachedViewport, driverViewport);
            assertArrayEquals(cachedDepth, driverDepth);
            assertArrayEquals(cachedScissor, driverScissor);
            GL41.glGetFloati_v(GL11.GL_VIEWPORT, 0, viewport);
            viewport.get(0, driverViewport);
            assertArrayEquals(new float[] {1.25f, 2.5f, 18, 20}, driverViewport);
            assertTrue(GLSMEnable.glIsEnabledi(GL11.GL_SCISSOR_TEST, 1));
            assertTrue(GL30.glIsEnabledi(GL11.GL_SCISSOR_TEST, 1));
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    @Test
    void rejectsWholeArrayWhenOneScissorHasNegativeSize() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        GLSMAttribStack.glPushAttrib(GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.glScissor(0, 0, 16, 16);
            GLSMRasterizer.glScissorArrayv(0, new int[] {1, 2, 8, 8, 0, 0, -1, 8});
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
            final int[] scissor = new int[4];
            GLSMQueries.glGetIntegeri_v(GL11.GL_SCISSOR_BOX, 0, scissor);
            assertArrayEquals(new int[] {0, 0, 16, 16}, scissor);
            GLSMQueries.glGetIntegeri_v(GL11.GL_SCISSOR_BOX, GL11.glGetInteger(GL41.GL_MAX_VIEWPORTS), scissor);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
            assertArrayEquals(new int[] {0, 0, 16, 16}, scissor);
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }
}
