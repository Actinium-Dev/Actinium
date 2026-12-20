package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemporalMasksGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize SIZE = new RenderSize(4, 1);
    private static final float TOLERANCE = 2f / 255f;
    private int output;

    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("TemporalMasksGLTest");
    }

    @BeforeEach
    void setUp() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        output = GLSMTextures.glGenTextures();
        WorldFramebufferAttachments.defineTexture(output, SIZE, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
    }

    @AfterEach
    void tearDown() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glDeleteTextures(output);
        GLSMRasterizer.disableScissorTest();
        GLSMBlend.disableBlend();
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMBlend.glColorMask(true, true, true, true);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void marksColorOnlyParticlesAndDepthChangesWithoutLeakingDrawState() {
        int sampler = GL33.glGenSamplers();
        int generated;
        try (var scene = scene(SIZE); var masks = new TemporalMasks()) {
            clear(scene, 0.5f, 0.9f);
            masks.begin();
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            masks.capture(scene.world());
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            paint(1, 0.75f, 1.0f, false);
            paint(2, 0.5f, 1.0f, true);
            paint(3, 0.5f, 0.4f, false);

            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, output);
            GLSMTextures.glBindSampler(3, sampler);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, scene.outputFramebuffer());
            GLSMRasterizer.glViewport(2, 1, 1, 1);
            GLSMBlend.enableBlend();
            GLSMBlend.glColorMask(false, true, false, false);
            GLSMDepthStencilAlpha.enableDepthTest();
            GLSMDepthStencilAlpha.glDepthMask(false);
            TemporalInputs inputs = masks.resolve(TemporalInputs.EMPTY, frame(scene), 0);
            assertEquals(scene.world().framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(scene.outputFramebuffer(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(GL13.GL_TEXTURE3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(output, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(sampler, GL11.glGetInteger(GL33.GL_SAMPLER_BINDING));
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            int[] colorMask = new int[4];
            GL11.glGetIntegerv(GL11.GL_COLOR_WRITEMASK, colorMask);
            assertArrayEquals(new int[]{0, 1, 0, 0}, colorMask);
            int[] viewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            assertArrayEquals(new int[]{2, 1, 1, 1}, viewport);

            generated = inputs.reactiveMaskTexture();
            assertMask(generated, 0f, 0.25f, 1f, 0f);
            assertMask(inputs.transparencyMaskTexture(), 0f, 0.5f, 1f, 0.4f);
        } finally {
            GLSMTextures.glBindSampler(3, 0);
            GL33.glDeleteSamplers(sampler);
        }
        int probe = GLSMTextures.glGenTextures();
        try {
            assertFalse(GL11.glIsTexture(generated));
        } finally {
            GLSMTextures.glDeleteTextures(probe);
        }
    }

    @Test
    void ignoresPostProcessingColorAndMergesExplicitMasksPerChannel() {
        try (var scene = scene(SIZE); var reference = scene(SIZE); var masks = new TemporalMasks()) {
            clear(reference, 0.2f, 0.9f);
            clear(scene, 0.9f, 0.9f);
            paint(2, 0.9f, 1f, true);
            masks.begin();
            int before = reference.world().iris$getDepthTextureId();
            var supplied = TemporalInputs.EMPTY.withMasks(output, null);
            var resolved = masks.resolve(supplied, frame(scene), before);
            assertEquals(output, resolved.reactiveMaskTexture());
            assertMask(resolved.transparencyMaskTexture(), 0f, 0f, 1f, 0f);

            masks.begin();
            var reverse = masks.resolve(TemporalInputs.EMPTY.withMasks(null, output), frame(scene), before);
            assertEquals(output, reverse.transparencyMaskTexture());
            assertMask(reverse.reactiveMaskTexture(), 0f, 0f, 1f, 0f);
            assertSame(reverse, masks.resolve(reverse, frame(scene), before));
        }
    }

    @Test
    void compositeSharesWorldAttachmentsAndPreservesEarlierChangesUntilFrameEnd() {
        try (var scene = scene(SIZE); var masks = new TemporalMasks()) {
            clear(scene, 0.25f, 0.9f);
            masks.begin();
            masks.capture(scene.world());
            paint(0, 1.0f, 1.0f, false);
            int original = scene.world().framebufferObject;
            int layered = masks.layeredFramebuffer(original);
            assertNotEquals(original, layered);
            assertEquals(original, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL11.GL_NONE, GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER,
                    GL30.GL_COLOR_ATTACHMENT1, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, layered);
            assertEquals(scene.world().framebufferTexture, attachment(GL30.GL_COLOR_ATTACHMENT0));
            assertEquals(scene.world().iris$getDepthTextureId(), attachment(GL30.GL_DEPTH_ATTACHMENT));
            var resolved = masks.resolve(TemporalInputs.EMPTY, frame(scene), 0);
            assertEquals(resolved.reactiveMaskTexture(), attachment(GL30.GL_COLOR_ATTACHMENT1));
            assertEquals(resolved.transparencyMaskTexture(), attachment(GL30.GL_COLOR_ATTACHMENT2));
            assertMask(resolved.reactiveMaskTexture(), 0.75f, 0f, 0f, 0f);
            masks.reset();
            assertSame(TemporalInputs.EMPTY, masks.resolve(TemporalInputs.EMPTY, frame(scene), 0));
            assertEquals(original, masks.layeredFramebuffer(original));

            try (var smaller = scene(new RenderSize(2, 1))) {
                clear(smaller, 0.75f, 0.5f);
                masks.begin();
                masks.capture(smaller.world());
                assertMask(masks.resolve(TemporalInputs.EMPTY, frame(smaller), 0).reactiveMaskTexture(), 0f, 0f);
            }
        }
    }

    @Test
    void failedCaptureRestoresCallerBindingsAndDoesNotPublishStaleMasks() {
        try (var scene = scene(SIZE); var masks = new TemporalMasks()) {
            // The borrowed depth name now refers to color storage.
            WorldFramebufferAttachments.defineTexture(scene.world().iris$getDepthTextureId(), SIZE,
                    GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, output);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, scene.outputFramebuffer());
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            masks.begin();
            assertThrows(IllegalStateException.class, () -> masks.capture(scene.world()));
            assertEquals(scene.outputFramebuffer(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(GL13.GL_TEXTURE2, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(output, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertSame(TemporalInputs.EMPTY, masks.resolve(TemporalInputs.EMPTY, frame(scene), 0));
        }
    }

    private WorldFramebufferAttachments scene(RenderSize size) {
        return new WorldFramebufferAttachments(size, GL11.GL_RGBA8, GL30.GL_DEPTH24_STENCIL8, output);
    }

    private WorldRenderFrame frame(WorldFramebufferAttachments scene) {
        var source = scene.world();
        var gl = new OpenGlFrame(source.framebufferTexture, source.iris$getDepthTextureId(), output, scene.outputFramebuffer());
        return new WorldRenderFrame(scene.source(), scene.source(), gl, null, null, ProjectionJitter.ZERO);
    }

    private static int attachment(int attachment) {
        return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, attachment,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
    }

    private static void clear(WorldFramebufferAttachments scene, float red, float depth) {
        WorldFramebuffer.bindNative(scene.world(), true);
        GLSMRasterizer.disableScissorTest();
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMBlend.glClearColor(red, 0, 0, 1);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glClearDepth(depth);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static void paint(int column, float red, float alpha, boolean writeDepth) {
        GLSMRasterizer.enableScissorTest();
        GLSMRasterizer.glScissor(column, 0, 1, 1);
        GLSMBlend.glClearColor(red, 0, 0, alpha);
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | (writeDepth ? GL11.GL_DEPTH_BUFFER_BIT : 0));
    }

    private static void assertMask(int texture, float... expected) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        assertEquals(expected.length, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH));
        assertEquals(1, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT));
        FloatBuffer values = BufferUtils.createFloatBuffer(expected.length);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RED, GL11.GL_FLOAT, values);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], values.get(i), TOLERANCE, "column " + i);
        }
    }
}
