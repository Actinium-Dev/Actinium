package com.dhj.actinium.test.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class WorldProbeImagesGLTest extends GLStateManagerIntegrationFixture {
    @TempDir Path directory;
    private int texture;

    @BeforeEach
    void prepare() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("WorldProbeImagesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
        texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    @AfterEach
    void release() {
        GLSMTextures.glDeleteTextures(texture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void cropsPaddedSceneAndConvertsUiFromPremultipliedToStraightAlpha() throws IOException {
        var rgba = BufferUtils.createByteBuffer(3 * 3 * 4);
        rgba.put(0, (byte) 64).put(1, (byte) 32).put(3, (byte) 128);
        rgba.put(4, (byte) 127);
        rgba.put(14, (byte) 255).put(15, (byte) 255);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 3, 3, 0, GL11.GL_RGBA,
            GL11.GL_UNSIGNED_BYTE, rgba);
        RenderSize size = new RenderSize(2, 2);
        try (var images = new WorldProbeImages(directory)) {
            images.color("scene", texture, size, false);
            images.color("ui", texture, size, true);
        }
        var scene = ImageIO.read(directory.resolve("scene.png").toFile());
        var ui = ImageIO.read(directory.resolve("ui.png").toFile());
        assertEquals(2, scene.getWidth());
        assertEquals(2, scene.getHeight());
        assertEquals(0xff0000ff, scene.getRGB(0, 0));
        assertEquals(0xff402000, scene.getRGB(0, 1));
        assertEquals(0xff7f0000, scene.getRGB(1, 1));
        assertEquals(0xff0000ff, ui.getRGB(0, 0));
        assertEquals(0x80804000, ui.getRGB(0, 1));
        assertEquals(0, ui.getRGB(1, 1));
        assertTrue(GL11.glIsTexture(texture));
    }

    @Test
    void readsSignedMotionAndOddWidthMasksWithNonstandardPackState() throws IOException {
        var size = new RenderSize(3, 130);
        int bottom = size.height() - 1;
        var vectors = BufferUtils.createFloatBuffer(size.width() * size.height() * 2);
        vectors.put(0, -2.5f).put(1, 4.25f).put(2, 40).put(3, -40);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG16F, size.width(), size.height(), 0,
            GL30.GL_RG, GL11.GL_FLOAT, vectors);
        int read = GLSMFramebuffer.glGenFramebuffers();
        int draw = GLSMFramebuffer.glGenFramebuffers();
        int buffer = GLSMBuffers.glGenBuffers();
        int clamp = GL11.glGetInteger(GL30.GL_CLAMP_READ_COLOR);
        GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
        try (var images = new WorldProbeImages(directory)) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glReadBuffer(GL11.GL_NONE);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, 64L, GL15.GL_STREAM_READ);
            GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
            GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 21);
            GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 3);
            GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 5);
            GLSMTextures.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, 1);
            GL30.glClampColor(GL30.GL_CLAMP_READ_COLOR, GL11.GL_TRUE);
            images.motion("motion", texture, size);
            var motion = ImageIO.read(directory.resolve("motion.png").toFile());
            assertEquals(0xff6ca280, motion.getRGB(0, bottom));
            assertEquals(0xffff0080, motion.getRGB(1, bottom));
            assertEquals(0xff808080, motion.getRGB(2, 0));
            assertEquals(GL11.GL_TRUE, GL11.glGetInteger(GL30.GL_CLAMP_READ_COLOR));

            var coverage = BufferUtils.createFloatBuffer(size.width() * size.height());
            coverage.put(0, 0.25f).put(1, 1).put(bottom * size.width(), 0.75f);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R32F, size.width(), size.height(), 0,
                GL11.GL_RED, GL11.GL_FLOAT, coverage);
            images.mask("depth", texture, size);
            var mask = ImageIO.read(directory.resolve("depth.png").toFile());
            assertEquals(0xff404040, mask.getRGB(0, bottom));
            assertEquals(0xffffffff, mask.getRGB(1, bottom));
            assertEquals(0xffbfbfbf, mask.getRGB(0, 0));
            assertEquals(buffer, GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(8, GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT));
            assertEquals(21, GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH));
            assertEquals(3, GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS));
            assertEquals(5, GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS));
            assertEquals(1, GL11.glGetInteger(GL11.GL_PACK_SWAP_BYTES));
            assertEquals(read, GLSMFramebuffer.getReadFramebuffer());
            assertEquals(read, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(draw, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));
            assertEquals(GL13.GL_TEXTURE2, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        } finally {
            GL30.glClampColor(GL30.GL_CLAMP_READ_COLOR, clamp);
            GLSMAttribStack.glPopClientAttrib();
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(read);
            GLSMFramebuffer.glDeleteFramebuffers(draw);
        }
    }

    @Test
    void missingStorageRestoresTheBorrowedFramebuffer() {
        int previous = GLSMFramebuffer.glGenFramebuffers();
        try (var images = new WorldProbeImages(directory)) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
            assertThrows(IllegalStateException.class, () -> images.mask("missing", texture, new RenderSize(4, 3)));
            assertEquals(previous, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(previous, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertTrue(GL11.glIsTexture(texture));
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(previous);
        }
    }
}
