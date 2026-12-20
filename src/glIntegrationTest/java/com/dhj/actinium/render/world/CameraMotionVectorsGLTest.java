package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraMotionVectorsGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize SIZE = new RenderSize(8, 4);
    private static final CameraMatrices.Position ORIGIN = new CameraMatrices.Position(28_000_000, 32, -24_000_000);
    private static final CameraMatrices.Position MOVED = new CameraMatrices.Position(28_000_000.25, 31.875, -24_000_000);
    private int depth;

    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("CameraMotionVectorsGLTest");
    }

    @BeforeEach
    void createDepth() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        depth = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
    }

    @AfterEach
    void deleteDepth() {
        GLSMTextures.glDeleteTextures(depth);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void reconstructsPixelDisplacementByDepthExcludingJitterAndSkyTranslation() {
        uploadDepth(SIZE, 0, 0.5f, 1);
        var now = frame(SIZE, MOVED, 0, new ProjectionJitter(0.375f, -0.5f));
        var last = frame(SIZE, ORIGIN, 0, new ProjectionJitter(-0.25f, 0.125f));
        try (var pass = new CameraMotionVectors()) {
            MotionVectorFrame result = pass.render(SIZE, depth, new CameraMatrices(now, last));
            assertEquals(Coverage.CAMERA, result.coverage());
            FloatBuffer motion = read(result);
            // At a 90 degree vertical FOV, a block at unit distance spans two input pixels.
            assertMotion(motion, 0, 0.5f, -0.25f);
            assertMotion(motion, 1, 0.25f, -0.125f);
            assertMotion(motion, 2, 0, 0);
            assertMotion(motion, 30, 0.5f, -0.25f);

            var stationary = frame(SIZE, MOVED, 0, new ProjectionJitter(-0.5f, 0.25f));
            assertZero(read(pass.render(SIZE, depth, new CameraMatrices(now, stationary))));
        }
    }

    @Test
    void infiniteSkyFollowsYawAndRejectsPositionsBehindThePreviousCamera() {
        var size = new RenderSize(9, 5);
        uploadDepth(size, 1);
        var now = frame(size, MOVED, 0, ProjectionJitter.ZERO);
        var last = frame(size, ORIGIN, (float) Math.atan(0.5), ProjectionJitter.ZERO);
        try (var pass = new CameraMotionVectors()) {
            FloatBuffer motion = read(pass.render(size, depth, new CameraMatrices(now, last)));
            assertMotion(motion, 22, -1.25f, 0);
            var away = frame(size, ORIGIN, (float) Math.PI, ProjectionJitter.ZERO);
            assertZero(read(pass.render(size, depth, new CameraMatrices(now, away))));
        }
    }

    @Test
    void clearsStaleMotionOnResetResizesAndReleasesOwnedTexture() {
        uploadDepth(SIZE, 0);
        var now = frame(SIZE, MOVED, 0, ProjectionJitter.ZERO);
        var last = frame(SIZE, ORIGIN, 0, ProjectionJitter.ZERO);
        var pass = new CameraMotionVectors();
        int owned;
        try (pass) {
            var first = pass.render(SIZE, depth, new CameraMatrices(now, null));
            assertZero(read(first));
            var moved = pass.render(SIZE, depth, new CameraMatrices(now, last));
            assertEquals(first.texture(), moved.texture());
            assertMotion(read(moved), 0, 0.5f, -0.25f);
            assertZero(read(pass.render(SIZE, depth, new CameraMatrices(now, null))));

            var next = new RenderSize(5, 3);
            uploadDepth(next, 0.5f);
            var resized = pass.render(next, depth, new CameraMatrices(frame(next, MOVED, 0, ProjectionJitter.ZERO), null));
            assertEquals(next, resized.size());
            assertZero(read(resized));
            owned = resized.texture();
        }
        int probe = GLSMTextures.glGenTextures();
        try {
            assertFalse(GL11.glIsTexture(owned));
            assertTrue(GL11.glIsTexture(depth));
            assertThrows(IllegalStateException.class, () -> pass.render(SIZE, depth, new CameraMatrices(now, last)));
        } finally {
            GLSMTextures.glDeleteTextures(probe);
        }
    }

    @Test
    void writesAllPixelsAndRestoresCallerState() {
        uploadDepth(SIZE, 0);
        var now = frame(SIZE, MOVED, 0, ProjectionJitter.ZERO);
        var last = frame(SIZE, ORIGIN, 0, ProjectionJitter.ZERO);
        int draw = GLSMFramebuffer.glGenFramebuffers();
        int vao = GLSMVertexInput.glGenVertexArrays();
        try (var pass = new CameraMotionVectors();
             var program = WorldRenderProgram.fullscreen("actinium:camera_motion.frag");
             var saved = new WorldFramebufferState()) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            GLSMVertexInput.glBindVertexArray(vao);
            program.bind();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
            GLSMRasterizer.glViewport(2, 3, 5, 7);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GLSMBlend.glColorMask(false, false, false, false);
            GLSMBlend.enableBlend();
            GLSMDepthStencilAlpha.enableDepthTest();
            GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
            MotionVectorFrame frame;
            try {
                frame = pass.render(SIZE, depth, new CameraMatrices(now, last));
                assertTrue(GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD));
            } finally {
                GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
            }
            assertEquals(draw, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            assertEquals(program.handle(), GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(GL13.GL_TEXTURE2, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(depth, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            int[] viewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            assertArrayEquals(new int[]{2, 3, 5, 7}, viewport);
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertMotion(read(frame), 31, 0.5f, -0.25f);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMFramebuffer.glDeleteFramebuffers(draw);
        }
    }

    private void uploadDepth(RenderSize size, float... samples) {
        FloatBuffer pixels = BufferUtils.createFloatBuffer(size.width() * size.height());
        while (pixels.hasRemaining()) pixels.put(samples[pixels.position() % samples.length]);
        pixels.flip();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F, size.width(), size.height(), 0,
                GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels);
    }

    private static CameraMatrices.Frame frame(RenderSize size, CameraMatrices.Position origin, float yaw,
                                              ProjectionJitter jitter) {
        Matrix4f stable = new Matrix4f().perspective((float) Math.toRadians(90),
                (float) size.width() / size.height(), 1, Float.POSITIVE_INFINITY).m22(-1).m32(-2);
        Matrix4f actual = TemporalProjection.create(stable, jitter, size).actual();
        return new CameraMatrices.Frame(stable.get(new float[16]), actual.get(new float[16]),
                new Matrix4f().rotateY(yaw).get(new float[16]), origin, origin, 1, Float.POSITIVE_INFINITY);
    }

    private static FloatBuffer read(MotionVectorFrame frame) {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, frame.texture());
        var size = frame.size();
        assertEquals(GL30.GL_RG16F, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT));
        assertEquals(size.width(), GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH));
        assertEquals(size.height(), GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT));
        ByteBuffer pixels = BufferUtils.createByteBuffer(size.width() * size.height() * 2 * Float.BYTES);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG, GL11.GL_FLOAT, pixels);
        return pixels.asFloatBuffer();
    }

    private static void assertMotion(FloatBuffer motion, int pixel, float x, float y) {
        assertEquals(x, motion.get(2 * pixel), 0.001f);
        assertEquals(y, motion.get(2 * pixel + 1), 0.001f);
    }

    private static void assertZero(FloatBuffer motion) {
        for (int i = 0; i < motion.capacity() / 2; i++) assertMotion(motion, i, 0, 0);
    }
}
