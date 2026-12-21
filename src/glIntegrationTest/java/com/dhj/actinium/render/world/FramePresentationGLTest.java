package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.world.WorldFramebufferGLTest.NativeTarget;
import com.gtnewhorizons.angelica.glsm.DisplaySwap;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45C;

import java.util.concurrent.atomic.AtomicInteger;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

final class FramePresentationGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("FramePresentationGLTest");
    }

    @BeforeEach
    void bindContext() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @Test
    void replacementSwapRunsOnlyDuringItsDisplayUpdateAndClearsOnFailure() {
        var calls = new AtomicInteger();
        try {
            DisplaySwap.arm(() -> {
                calls.incrementAndGet();
                return true;
            });
            GLStateManager.updateDisplay(false);
            assertEquals(1, calls.get());
            assertFalse(DisplaySwap.cancel());
            DisplaySwap.arm(() -> { throw new IllegalStateException("Failed swap"); });
            assertThrows(IllegalStateException.class, () -> GLStateManager.updateDisplay(false));
            assertFalse(DisplaySwap.cancel());
            DisplaySwap.arm(() -> true);
            assertTrue(DisplaySwap.cancel());
        } finally {
            DisplaySwap.cancel();
        }
    }

    @Test
    void detectsWindowBufferingWhileWorldTargetsAreBoundAndRestoresBothBindings() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        boolean doubleBuffered = GL11.glGetBoolean(GL11.GL_DOUBLEBUFFER);
        int draw = GLSMFramebuffer.glGenFramebuffers();
        int read = GLSMFramebuffer.glGenFramebuffers();
        try (FramePresentation display = new FramePresentationImpl()) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);

            assertEquals(doubleBuffered, display.doubleBuffered());
            assertEquals(draw, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(read, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(draw, GLSMFramebuffer.getDrawFramebuffer());
            assertEquals(read, GLSMFramebuffer.getReadFramebuffer());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(draw);
            GLSMFramebuffer.glDeleteFramebuffers(read);
        }
    }

    @Test
    void invalidIntegerOutputLeavesTheRealDrawTargetAndBorrowedTexturesIntact() {
        RenderSize size = new RenderSize(8, 4);
        try (var saved = new WorldFramebufferState(); var image = new WorldColorTarget();
             FramePresentation display = new FramePresentationImpl()) {
            image.bind(size, GL11.GL_RGBA8);
            int integer = GLSMTextures.glGenTextures();
            try {
                WorldFramebufferAttachments.defineTexture(integer, size, GL30.GL_RGBA8UI,
                    GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, image.texture());
                assertThrows(IllegalArgumentException.class, () -> display.validate(integer, size));
                display.validate(image.texture(), size);
                display.close();

                assertEquals(image.framebuffer(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(GL13.GL_TEXTURE1, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                assertEquals(image.texture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertTrue(GL11.glIsTexture(integer));
                assertTrue(GL11.glIsTexture(image.texture()));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMTextures.glDeleteTextures(integer);
            }
        }
    }

    @Test
    void uiRequiresFourChannelsEvenForOtherwiseBlittableImages() {
        RenderSize size = new RenderSize(8, 4);
        try (var saved = new WorldFramebufferState(); var image = new WorldColorTarget();
             FramePresentation display = new FramePresentationImpl()) {
            for (int format : new int[]{GL30.GL_R8, GL30.GL_RG16F, GL11.GL_RGB8}) {
                image.bind(size, format);
                display.validate(image.texture(), size);
                assertThrows(IllegalArgumentException.class, () -> display.validateUi(image.texture(), size));
            }
            image.bind(size, GL11.GL_RGBA8);
            display.validateUi(image.texture(), size);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void arrayTextureCannotBorrowTheDimensionsOfTheBoundTwoDimensionalImage() {
        RenderSize size = new RenderSize(8, 4);
        try (var saved = new WorldFramebufferState(); var image = new WorldColorTarget();
             FramePresentation display = new FramePresentationImpl()) {
            image.bind(size, GL11.GL_RGBA8);
            int array = GLSMTextures.glGenTextures();
            try {
                GLSMTextures.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, array);
                assertThrows(IllegalArgumentException.class, () -> display.validate(array, size));
                assertEquals(array, GL11.glGetInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY));
                assertEquals(image.texture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMTextures.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
                GLSMTextures.glDeleteTextures(array);
            }
        }
    }

    @Test
    void verifiesTheActualBindingWhenTheDriverRejectsTextureTargetQueries() {
        var caps = GL.getCapabilities();
        assumeTrue(caps.OpenGL45 || caps.GL_ARB_direct_state_access);
        RenderSize size = new RenderSize(8, 4);
        try (var saved = new WorldFramebufferState(); var main = new NativeTarget(size); var images = new PresentationImages()) {
            int array = GL45C.glCreateTextures(GL30.GL_TEXTURE_2D_ARRAY);
            int ui = GL45C.glCreateTextures(GL11.GL_TEXTURE_2D);
            int integer = GL45C.glCreateTextures(GL11.GL_TEXTURE_2D);
            try {
                GL45C.glTextureStorage3D(array, 1, GL11.GL_RGBA8, size.width(), size.height(), 1);
                GL45C.glTextureStorage2D(ui, 1, GL11.GL_RGBA8, size.width(), size.height());
                GL45C.glTextureStorage2D(integer, 1, GL30.GL_R8UI, size.width(), size.height());
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, main.framebufferTexture);
                try (var dsa = mockStatic(GL45C.class)) {
                    dsa.when(() -> GL45C.glGetTextureParameteri(anyInt(), eq(GL45C.GL_TEXTURE_TARGET)))
                        .thenAnswer(call -> {
                            // Reproduce the A310's GL_INVALID_ENUM with a real driver error flag.
                            GL11C.glEnable(GL11.GL_TEXTURE_BINDING_2D);
                            return 0;
                        });
                    dsa.when(() -> GL45C.glGetTextureLevelParameteri(anyInt(), anyInt(), anyInt())).thenCallRealMethod();
                    assertEquals(GL11.GL_RGBA8, WorldTexture.require(ui, size, "Presentation source"));
                    assertThrows(IllegalArgumentException.class, () -> WorldTexture.require(array, size, "Array"));
                    assertEquals(GL30.GL_TEXTURE_2D_ARRAY, RENDER_BACKEND.getTextureParameteri(array, GL30.GL_TEXTURE_2D_ARRAY, GL45C.GL_TEXTURE_TARGET));
                    assertThrows(IllegalArgumentException.class, () -> WorldTexture.require(ui, new RenderSize(4, 4), "UI"));
                    assertThrows(IllegalArgumentException.class, () -> WorldTexture.requireRed(integer, size, "Mask"));
                    dsa.verify(() -> GL45C.glGetTextureParameteri(anyInt(), eq(GL45C.GL_TEXTURE_TARGET)));
                }
                assertEquals(GL13.GL_TEXTURE1, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                assertEquals(main.framebufferTexture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(main.framebufferTexture, GLStateManager.getTextures().getTextureUnitBindings(1).getBinding());
                images.capture(main);
                images.endCapture();
                assertTrue(GL11.glIsTexture(images.hudlessTexture()));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());

                GLStateManager.bindDisplayContext(new Object(), context);
                try (var dsa = mockStatic(GL45C.class)) {
                    dsa.when(() -> GL45C.glGetTextureParameteri(ui, GL45C.GL_TEXTURE_TARGET)).thenReturn(0);
                    assertEquals(0, RENDER_BACKEND.getTextureParameteri(ui, GL11.GL_TEXTURE_2D, GL45C.GL_TEXTURE_TARGET));
                }
            } finally {
                GL11.glDeleteTextures(integer);
                GL11.glDeleteTextures(array);
                GL11.glDeleteTextures(ui);
            }
            assertThrows(IllegalArgumentException.class, () -> WorldTexture.require(ui, size, "Deleted UI"));
        }
    }

    @Test
    void checksNativeTextureTargetsWithoutDisturbingTheCurrentBinding() {
        var caps = GL.getCapabilities();
        assumeTrue(caps.OpenGL45 || caps.GL_ARB_direct_state_access);
        RenderSize size = new RenderSize(8, 4);
        try (var saved = new WorldFramebufferState(); var image = new WorldColorTarget();
             FramePresentation display = new FramePresentationImpl()) {
            image.bind(size, GL11.GL_RGBA8);
            int array = GL45C.glCreateTextures(GL30.GL_TEXTURE_2D_ARRAY);
            int ui = GL45C.glCreateTextures(GL11.GL_TEXTURE_2D);
            try {
                GL45C.glTextureStorage3D(array, 1, GL11.GL_RGBA8, size.width(), size.height(), 2);
                GL45C.glTextureStorage2D(ui, 1, GL11.GL_RGBA8, size.width(), size.height());
                assertThrows(IllegalArgumentException.class, () -> display.validateUi(array, size));
                display.validateUi(ui, size);
                assertEquals(image.texture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GL11.glDeleteTextures(array);
                GL11.glDeleteTextures(ui);
            }
        }
    }

    @Test
    void restoresTheRealFrameDrawStateAfterAProviderAborts() {
        RenderSize size = new RenderSize(8, 4);
        try (var saved = new WorldFramebufferState(); var image = new WorldColorTarget();
             FramePresentation display = new FramePresentationImpl()) {
            image.bind(size, GL11.GL_RGBA8);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            GLSMBlend.enableBlend();
            GLSMRasterizer.glViewport(1, 2, 5, 6);
            var failure = new IllegalStateException("Frame generation interrupted");
            assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                try (var callback = display.saveState()) {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                    GLSMBlend.disableBlend();
                    GLSMRasterizer.glViewport(0, 0, 1, 1);
                    throw failure;
                }
            }));
            int[] viewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            assertArrayEquals(new int[]{1, 2, 5, 6}, viewport);
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(image.framebuffer(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }
}
