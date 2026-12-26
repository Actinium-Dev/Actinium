package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BloomPassGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void callbacksSeeACleanSharedTargetAcrossActiveAndEmptyGroups() {
        int initial = GLSMFramebuffer.getDrawFramebuffer();
        int initialRead = GLSMFramebuffer.getReadFramebuffer();
        int unitTexture = GLStateManager.getBoundTextureForServerState();
        try (Target main = new Target(); Target bloom = new Target()) {
            int depth = GLSMTextures.glGenTextures();
            try {
                main.bindFramebuffer(true);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
                var pixels = BufferUtils.createFloatBuffer(4).put(new float[]{0.25f, 0.75f, 0.75f, 0.25f}).flip();
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, 2, 2, 0,
                    GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels);
                GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
                assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
                float[] before = readDepth();
                GLSMRasterizer.glViewport(1, 2, 3, 4);
                GLSMBlend.glClearColor(0.125f, 0.25f, 0.375f, 0.5f);
                BloomStateGuard.push();
                try {
                    var pass = BloomStateGuard.current();
                    pass.bind(main, true, null, null);
                    assertTrue(pass.acceptTicket(true));
                    assertEquals(0, bloom.binds);
                    submitTarget(pass, bloom);
                    assertEquals(1, bloom.binds);
                    assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
                    assertArrayEquals(before, readDepth());
                    assertFalse(pass.skipTerrainCopy(main, true), "no current view");
                    main.bindFramebuffer(true);
                    submitTarget(pass, bloom);
                    assertTrue(pass.acceptTicket(true));
                    GLSMBlend.glClearColor(1, 0, 0, 1);
                    GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                    assertEquals(255, red());
                    assertTrue(pass.runFilter(true));
                    assertFalse(pass.skipOutput());
                    main.bindFramebuffer(true);

                    submitTarget(pass, bloom);
                    assertEquals(0, red(), "an all-rejected group must not expose the preceding effect");
                    assertFalse(pass.acceptTicket(false));
                    assertTrue(pass.skipInput(bloom));
                    assertFalse(pass.runFilter(false));
                    assertTrue(pass.skipOutput());
                    int binds = bloom.binds;
                    submitTarget(pass, bloom);
                    assertEquals(binds, bloom.binds, "the current empty target is reusable");
                    assertFalse(pass.acceptTicket(false));
                    BloomStateGuard.push();
                    try {
                        var nested = BloomStateGuard.current();
                        assertNotSame(pass, nested);
                        assertFalse(nested.skipOutput());
                        main.bindFramebuffer(true);
                        nested.acceptTicket(true);
                    } finally {
                        BloomStateGuard.pop();
                    }
                    assertSame(pass, BloomStateGuard.current());
                    assertTrue(pass.skipOutput());
                    assertEquals(0, red());
                    assertTrue(pass.acceptTicket(true));
                    assertFalse(pass.acceptTicket(false));
                    assertTrue(pass.runFilter(false), "active Unreal still runs");
                    assertFalse(pass.skipOutput());
                    assertArrayEquals(before, readDepth());
                } finally {
                    BloomStateGuard.pop();
                }
                assertEquals(main.framebufferObject, GLSMFramebuffer.getDrawFramebuffer());
                assertEquals(main.framebufferObject, GLSMFramebuffer.getReadFramebuffer());
                int[] viewport = new int[4];
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertArrayEquals(new int[]{1, 2, 3, 4}, viewport);
                float[] clear = new float[4];
                GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
                assertArrayEquals(new float[]{0.125f, 0.25f, 0.375f, 0.5f}, clear);
                assertArrayEquals(before, readDepth());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMTextures.glDeleteTextures(depth);
            }
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, unitTexture);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, initial);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, initialRead);
        }
    }

    @Test
    void nestedViewCanResizeAndClearWithoutOverwritingTheOuterImage() {
        try (Target outer = new Target(); Target scene = new Target()) {
            assertFalse(BloomStateGuard.push());
            try {
                var pass = BloomStateGuard.current();
                pass.bind(scene, true, null, null);
                submitTarget(pass, outer);
                GLSMBlend.glClearColor(1, 0, 0, 1);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                assertEquals(255, red());
                assertTrue(BloomStateGuard.push());
                Target temporary = null;
                int innerId;
                try {
                    temporary = new Target(3, 5);
                    innerId = temporary.framebufferObject;
                    var nested = BloomStateGuard.current();
                    nested.bind(scene, true, null, null);
                    submitTarget(nested, temporary);
                    assertEquals(0, red());
                } finally {
                    BloomStateGuard.pop(temporary);
                }
                assertFalse(GL30.glIsFramebuffer(innerId));
                assertEquals(outer.framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(outer.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(255, red());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                BloomStateGuard.pop();
            }
        }
    }

    @Test
    void aRejectedTicketCannotHideAColorClearOrBlit() {
        try (Target main = new Target(); Target bloom = new Target()) {
            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(main, true, null, null);
                GLSMBlend.glClearColor(1, 0, 0, 1);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                submitTarget(pass, bloom);
                submitTarget(pass, bloom);
                GLSMBlend.glClearColor(1, 0, 0, 1);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                assertFalse(pass.acceptTicket(false));
                assertFalse(pass.skipInput(bloom));
                assertTrue(pass.runFilter(true));
                assertEquals(255, red());

                submitTarget(pass, bloom);
                assertEquals(0, red());
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.framebufferObject);
                GLSMFramebuffer.glBlitFramebuffer(0, 0, 2, 2, 0, 0, 2, 2, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, bloom.framebufferObject);
                assertEquals(255, red());
                assertFalse(pass.skipInput(bloom));
                assertTrue(pass.runFilter(true));
                submitTarget(pass, bloom);
                assertEquals(0, red());
                assertTrue(pass.skipInput(bloom));
                submitTarget(pass, bloom);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.framebufferObject);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, bloom.framebufferTexture);
                GLSMTextures.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, 2, 2);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, bloom.framebufferObject);
                assertFalse(pass.acceptTicket(false));
                assertFalse(pass.skipInput(bloom), "a texture copy bypasses framebuffer clear and blit");
                assertEquals(255, red());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                BloomStateGuard.pop();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyRebindingBloomForDrawingInvalidatesEmptyTerrain(boolean foreignBloom) {
        try (Target main = new Target(); Target bloom = new Target()) {
            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(main, true, null, null);
                pass.beginTerrain(bloom, true);
                GLStateManager.enableBlend();
                GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, bloom.framebufferTexture);
                assertTrue(pass.skipTerrainCopy(main, true));
                pass.watchTranslucentLayer();
                assertEquals(main.framebufferObject, GLSMFramebuffer.getDrawFramebuffer());
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, bloom.framebufferObject);
                if (foreignBloom) GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, bloom.framebufferObject);
                GLSMBlend.glClearColor(1, 0, 0, 1);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                assertEquals(foreignBloom ? 255 : 0, red());
                main.bindFramebuffer(true);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, main.framebufferTexture);
                GLSMBlend.glBlendFunc(GL11.GL_DST_ALPHA, GL11.GL_ZERO);
                assertEquals(!foreignBloom, pass.skipInput(bloom));
                assertEquals(foreignBloom, pass.runFilter(true));
                assertEquals(!foreignBloom, pass.skipOutput());
                long transfers = GLStateManager.ctx().colorTransferGeneration;
                submitTarget(pass, bloom);
                assertEquals(0, red());
                assertEquals(foreignBloom ? 1 : 0, GLStateManager.ctx().colorTransferGeneration - transfers);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                BloomStateGuard.pop();
            }
        }
    }

    static void submitTarget(BloomPass pass, Target bloom) {
        pass.scheduleClear(bloom);
        pass.bind(bloom, true, null, null);
        assertEquals(bloom.framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(bloom.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
    }

    static int red() {
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        return Byte.toUnsignedInt(pixel.get(0));
    }

    private static float[] readDepth() {
        var depth = new float[4];
        GL11.glReadPixels(0, 0, 2, 2, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        return depth;
    }

    static final class Target extends Framebuffer implements AutoCloseable {
        static final int SIZE = 2;
        int binds;

        Target() {
            this(SIZE, SIZE);
        }

        Target(int width, int height) {
            super(width, height, false);
            setFramebufferColor(0, 0, 0, 0);
        }

        @Override public void createBindFramebuffer(int width, int height) {
            framebufferWidth = width;
            framebufferHeight = height;
            framebufferTextureWidth = width;
            framebufferTextureHeight = height;
            framebufferObject = GLSMFramebuffer.glGenFramebuffers();
            framebufferTexture = GLSMTextures.glGenTextures();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, framebufferTexture);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebufferObject);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, framebufferTexture, 0);
        }

        @Override public void bindFramebuffer(boolean viewport) {
            binds++;
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebufferObject);
            if (viewport) GLSMRasterizer.glViewport(0, 0, framebufferWidth, framebufferHeight);
        }

        @Override public void deleteFramebuffer() {
            GLSMFramebuffer.glDeleteFramebuffers(framebufferObject);
            GLSMTextures.glDeleteTextures(framebufferTexture);
        }

        @Override public void close() {
            deleteFramebuffer();
        }
    }
}
