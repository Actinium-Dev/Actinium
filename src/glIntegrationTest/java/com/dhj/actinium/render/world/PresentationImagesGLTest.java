package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.world.WorldFramebufferGLTest.NativeTarget;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PresentationImagesGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize SIZE = new RenderSize(4, 3);

    @BeforeAll
    static void configure() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("PresentationImagesGLTest");
    }

    @BeforeEach
    void prepare() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @AfterEach
    void checkDriver() {
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void extractsOverlappingTranslucentWidgetsWithoutChangingTheCompleteImage() {
        int vao = GLSMVertexInput.glGenVertexArrays();
        try (var saved = new WorldFramebufferState();
             var main = new NativeTarget(SIZE); var other = new NativeTarget(SIZE);
             var images = new PresentationImages(); var solid = fillProgram();
             var draw = new WorldFullscreenState(vao, SIZE, 0)) {
            WorldFramebuffer.bindNative(main, true);
            GLSMBlend.glClearColor(1, 0, 0, 0.75f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            images.capture(main);
            assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
            WorldFramebuffer.bindNative(other, true);
            assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
            WorldFramebuffer.bindNative(main, true);
            assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 2, SIZE.height());
            solid.bind();
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GLSMRasterizer.glScissor(0, 0, 1, SIZE.height());
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            // Destination inversion is visible even when the draw masks out alpha.
            GLSMBlend.glColorMask(true, true, true, false);
            GLSMRasterizer.glScissor(2, 0, 1, SIZE.height());
            GLSMBlend.glBlendFunc(GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            images.endCapture();
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertEquals(GL11.GL_ONE_MINUS_SRC_COLOR, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
            assertEquals(solid.handle(), GLSMPrograms.getActiveProgram());
            assertEquals(main.framebufferObject, GLSMFramebuffer.getDrawFramebuffer());
            assertPixel(images.hudlessTexture(), 0, 255, 0, 0, 191);
            assertPixel(main.framebufferTexture, 0, 64, 0, 191, 191);
            assertPixel(main.framebufferTexture, 1, 127, 0, 128, 191);
            int ui = images.uiTexture(main);
            assertPixel(ui, 0, 0, 0, 191, 191);
            assertPixel(ui, 1, 0, 0, 128, 128);
            assertPixel(ui, 2, 255, 0, 255, 255);
            assertPixel(ui, 3, 0, 0, 0, 0);
        } finally {
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    @Test
    void derivesVignetteOpacityFromAttenuationInsteadOfSourceAlpha() {
        int vao = GLSMVertexInput.glGenVertexArrays();
        try (var saved = new WorldFramebufferState(); var main = new NativeTarget(SIZE);
             var images = new PresentationImages(); var solid = fillProgram();
             var vignette = fillProgram("""
                 #version 130
                 out vec4 color;
                 void main() {
                     color = vec4(vec3(gl_FragCoord.x < 2.0 ? 0.25 : 0.0), 1.0);
                 }
                 """);
             var draw = new WorldFullscreenState(vao, SIZE, 0)) {
            WorldFramebuffer.bindNative(main, true);
            GLSMBlend.glClearColor(1, 1, 1, 1);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            images.capture(main);
            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFuncSeparate(GL11.GL_ZERO, GL11.GL_ONE_MINUS_SRC_COLOR, GL11.GL_ONE, GL11.GL_ZERO);
            vignette.bind();
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, SIZE.height());
            GLSMBlend.defaultBlendFunc();
            solid.bind();
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            images.endCapture();
            assertPixel(main.framebufferTexture, 0, 95, 95, 223, 255);
            assertPixel(main.framebufferTexture, 1, 191, 191, 191, 255);
            int ui = images.uiTexture(main);
            assertPixel(ui, 0, 0, 0, 128, 160);
            assertPixel(ui, 1, 0, 0, 0, 64);
            assertPixel(ui, 2, 0, 0, 0, 0);
        } finally {
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    @Test
    void tracksRgbOnlyWidgetsWithoutTreatingAlphaClearsOrNestedFramebuffersAsUi() {
        int vao = GLSMVertexInput.glGenVertexArrays();
        try (var saved = new WorldFramebufferState();
             var main = new NativeTarget(SIZE); var other = new NativeTarget(SIZE);
             var images = new PresentationImages(); var solid = fillProgram();
             var draw = new WorldFullscreenState(vao, SIZE, 0)) {
            WorldFramebuffer.bindNative(main, true);
            GLSMBlend.glClearColor(1, 0, 0, 0.25f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMBlend.glColorMask(true, true, true, false);
            GLSMBlend.enableBlend();
            GLSMBlend.defaultBlendFunc();
            images.capture(main);
            assertFalse(GLSMBlend.getColorMask().alpha);
            WorldFramebuffer.bindNative(other, true);
            assertFalse(alphaWritable());
            WorldFramebuffer.bindNative(main, true);
            int depth = GLSMAttribStack.getAttribDepth();
            GLSMAttribStack.pushState(GL11.GL_COLOR_BUFFER_BIT);
            try {
                GLSMBlend.glColorMask(false, false, false, true);
                GLSMBlend.glClearColor(0, 0, 0, 1);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            } finally {
                GLSMAttribStack.popStateTo(depth);
            }
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, SIZE.height());
            solid.bind();
            Runnable savedFlush = BatchStateGuard.flush;
            try {
                BatchStateGuard.flush = () -> {
                    BatchStateGuard.flush = savedFlush;
                    GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                };
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            } finally {
                BatchStateGuard.flush = savedFlush;
            }
            images.endCapture();
            assertFalse(alphaWritable());
            assertFalse(GLSMBlend.getColorMask().alpha);
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertPixel(images.uiTexture(main), 0, 0, 0, 128, 128);
            assertPixel(images.uiTexture(main), 1, 0, 0, 0, 0);
            assertPixel(main.framebufferTexture, 0, 127, 0, 128, 64);
        } finally {
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    @Test
    void restoresCoverageAndInvalidatesUiAfterADeferredDrawFails() {
        try (var saved = new WorldFramebufferState(); var main = new NativeTarget(SIZE);
             var images = new PresentationImages()) {
            WorldFramebuffer.bindNative(main, true);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMRasterizer.disableScissorTest();
            GLSMBlend.glClearColor(0, 1, 0, 0.5f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMBlend.defaultBlendFunc();
            images.capture(main);
            var failure = new IllegalStateException("HUD flush failed");
            Runnable savedFlush = BatchStateGuard.flush;
            try {
                BatchStateGuard.flush = () -> {
                    BatchStateGuard.flush = savedFlush;
                    throw failure;
                };
                assertSame(failure, assertThrows(IllegalStateException.class, images::endCapture));
            } finally {
                BatchStateGuard.flush = savedFlush;
            }
            assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
            assertThrows(IllegalStateException.class, () -> images.uiTexture(main));
            assertPixel(main.framebufferTexture, 0, 0, 255, 0, 128);
            images.capture(main);
            images.close();
            assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
            assertPixel(main.framebufferTexture, 0, 0, 255, 0, 128);
        }
    }

    @Test
    void drawsToTheWindowBackBufferAndRestoresItsOwnSelection() {
        try (var saved = new WorldFramebufferState(); var main = new NativeTarget(SIZE);
             var images = new PresentationImages()) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            int previousDraw = GL11.glGetInteger(GL11.GL_DRAW_BUFFER);
            int previousRead = GL11.glGetInteger(GL11.GL_READ_BUFFER);
            try {
                GLSMFramebuffer.glDrawBuffer(GL11.GL_NONE);
                WorldFramebuffer.bindNative(main, true);
                GLSMBlend.glColorMask(true, true, true, true);
                GLSMRasterizer.disableScissorTest();
                GLSMBlend.glClearColor(0, 1, 0, 1);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GLSMRasterizer.enableScissorTest();
                GLSMRasterizer.glScissor(0, 0, 0, 0);
                images.validate(main.framebufferTexture, SIZE);
                images.draw(main.framebufferTexture, SIZE);
                assertEquals(main.framebufferObject, GLSMFramebuffer.getDrawFramebuffer());
                assertEquals(GL30.GL_COLOR_ATTACHMENT0, GLSMFramebuffer.getDrawBuffer().getValue());
                assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
                GLSMFramebuffer.glReadBuffer(GL11.GL_BACK);
                ByteBuffer pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(0, Byte.toUnsignedInt(pixel.get(0)));
                assertEquals(255, Byte.toUnsignedInt(pixel.get(1)));
                assertEquals(0, Byte.toUnsignedInt(pixel.get(2)));
            } finally {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                GLSMFramebuffer.glDrawBuffer(previousDraw);
                GLSMFramebuffer.glReadBuffer(previousRead);
            }
        }
    }

    @Test
    void validatesBeforeBlittingPreservesBindingsAndReusesStorageAcrossFrames() {
        try (var saved = new WorldFramebufferState(); var main = new NativeTarget(SIZE);
             var other = new NativeTarget(SIZE); var images = new PresentationImages()) {
            WorldFramebuffer.bindNative(main, true);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMRasterizer.disableScissorTest();
            GLSMBlend.glClearColor(0, 1, 0, 1);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, other.framebufferObject);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, other.framebufferTexture);
            images.capture(main);
            int scene = images.hudlessTexture();
            images.endCapture();
            int ui = images.uiTexture(main);
            images.validate(scene, SIZE);
            assertThrows(IllegalArgumentException.class, () -> images.validate(scene, new RenderSize(2, 3)));
            assertThrows(IllegalArgumentException.class, () -> images.validate(0, SIZE));
            images.draw(scene, SIZE);
            assertEquals(main.framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(other.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(GL13.GL_TEXTURE2, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(other.framebufferTexture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            images.capture(main);
            images.endCapture();
            assertEquals(scene, images.hudlessTexture());
            assertEquals(ui, images.uiTexture(main));
            images.capture(main);
            main.rebuild(new RenderSize(5, 6));
            images.endCapture();
            assertThrows(IllegalStateException.class, () -> images.uiTexture(main));
            images.capture(main);
            images.endCapture();
            images.validate(images.uiTexture(main), new RenderSize(5, 6));
            images.close();
            int probe = GLSMTextures.glGenTextures();
            try {
                assertFalse(GL11.glIsTexture(ui));
                assertFalse(GL11.glIsTexture(scene));
                assertTrue(GL11.glIsTexture(main.framebufferTexture));
            } finally {
                GLSMTextures.glDeleteTextures(probe);
            }
        }
    }

    private static boolean alphaWritable() {
        ByteBuffer mask = BufferUtils.createByteBuffer(4);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
        return mask.get(3) != 0;
    }

    private static WorldRenderProgram fillProgram() {
        return fillProgram("""
            #version 130
            out vec4 color;
            void main() { color = vec4(0.0, 0.0, 1.0, 0.5); }
            """);
    }

    private static WorldRenderProgram fillProgram(String fragment) {
        return WorldRenderProgram.compile("""
            #version 130
            void main() {
                vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
                gl_Position = vec4(p, 0.0, 1.0);
            }
            """, fragment);
    }

    private static void assertPixel(int texture, int x, int... expected) {
        try (var ignored = new WorldFramebufferState()) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            ByteBuffer rgba = BufferUtils.createByteBuffer(SIZE.width() * SIZE.height() * 4);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
            for (int i = 0; i < 4; i++) {
                assertEquals(expected[i], Byte.toUnsignedInt(rgba.get(x * 4 + i)), 1.0, "x=" + x + " channel=" + i);
            }
        }
    }
}
