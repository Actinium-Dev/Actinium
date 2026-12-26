package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GLSM_PixelBufferUpload_GLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void enableStateCaching() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("GLSM_PixelBufferUpload_GLTest");
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D})
    void imageAndSubImageReadDifferentUnpackOffsets(int target) {
        int texture = GLStateManager.glGenTextures();
        int pbo = GLSMBuffers.glGenBuffers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLStateManager.glBindTexture(target, texture);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
            ByteBuffer source = stack.malloc(10 * Integer.BYTES);
            for (int i = 0; i < source.remaining(); i++) source.put(i, (byte) (i + 1));
            GLSMBuffers.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, source, GL15.GL_STREAM_DRAW);
            long offset = 2L * Integer.BYTES;
            switch (target) {
                case GL11.GL_TEXTURE_1D -> GLStateManager.glTexImage1D(target, 0, GL11.GL_RGBA8, 8, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, offset);
                case GL11.GL_TEXTURE_2D -> GLStateManager.glTexImage2D(target, 0, GL11.GL_RGBA8, 4, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, offset);
                case GL12.GL_TEXTURE_3D -> GLStateManager.glTexImage3D(target, 0, GL11.GL_RGBA8, 2, 2, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, offset);
            }
            ByteBuffer expected = source.position((int) offset).slice().order(source.order());
            assertPixels(target, expected);
            long patch = Integer.BYTES;
            switch (target) {
                case GL11.GL_TEXTURE_1D -> GLStateManager.glTexSubImage1D(target, 0, 7, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, patch);
                case GL11.GL_TEXTURE_2D -> GLStateManager.glTexSubImage2D(target, 0, 3, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, patch);
                case GL12.GL_TEXTURE_3D -> GLStateManager.glTexSubImage3D(target, 0, 1, 1, 1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, patch);
            }
            expected.putInt(expected.limit() - Integer.BYTES, source.getInt((int) patch));
            assertPixels(target, expected);
            assertEquals(pbo, GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
        } finally {
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(pbo);
            GLStateManager.glBindTexture(target, 0);
            GLStateManager.glDeleteTextures(texture);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D})
    void typedUploadsUseTheRemainingBytesAndRestoreUnpackBinding(int target) {
        int texture = GLStateManager.glGenTextures();
        int pbo = GLSMBuffers.glGenBuffers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLStateManager.glBindTexture(target, texture);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
            ByteBuffer source = stack.malloc(24);
            for (int i = 0; i < source.remaining(); i++) source.put(i, (byte) (i + 1));
            var shorts = source.asShortBuffer().position(4).limit(8);
            var ints = source.asIntBuffer().position(2).limit(4);
            var floats = source.asFloatBuffer().position(4);
            var doubles = source.asDoubleBuffer().position(2);
            ByteBuffer first = source.slice(8, 8);
            ByteBuffer second = source.slice(16, 8);
            switch (target) {
                case GL11.GL_TEXTURE_1D -> {
                    GLStateManager.glTexImage1D(target, 0, GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexSubImage1D(target, 0, 0, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, doubles);
                    assertPixels(target, second);
                    GLStateManager.glTexImage1D(target, 0, GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, ints);
                    assertPixels(target, first);
                    GLStateManager.glTexSubImage1D(target, 0, 0, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, floats);
                    assertPixels(target, second);
                    GLStateManager.glTexSubImage1D(target, 0, 0, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexImage1D(target, 0, GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, floats);
                    assertPixels(target, second);
                    GLStateManager.glTexSubImage1D(target, 0, 0, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, ints);
                    assertPixels(target, first);
                    GLStateManager.glTexImage1D(target, 0, GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, doubles);
                }
                case GL11.GL_TEXTURE_2D -> {
                    assertThrows(IllegalArgumentException.class, () -> GLStateManager.glTexImage2D(target, 0,
                        GL11.GL_RGBA8, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, ShortBuffer.allocate(4)));
                    GLStateManager.glTexImage2D(target, 0, GL11.GL_RGBA8, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexSubImage2D(target, 0, 0, 0, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, doubles);
                    assertPixels(target, second);
                    GLStateManager.glTexSubImage2D(target, 0, 0, 0, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexSubImage2D(target, 0, 0, 0, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, floats);
                }
                case GL12.GL_TEXTURE_3D -> {
                    GLStateManager.glTexImage3D(target, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ShortBuffer) null);
                    GLStateManager.glTexSubImage3D(target, 0, 0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, ints);
                    assertPixels(target, first);
                    GLStateManager.glTexImage3D(target, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, doubles);
                    assertPixels(target, second);
                    GLStateManager.glTexSubImage3D(target, 0, 0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexImage3D(target, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, floats);
                    assertPixels(target, second);
                    GLStateManager.glTexImage3D(target, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexSubImage3D(target, 0, 0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, doubles);
                    assertPixels(target, second);
                    GLStateManager.glTexSubImage3D(target, 0, 0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shorts);
                    assertPixels(target, first);
                    GLStateManager.glTexSubImage3D(target, 0, 0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, floats);
                }
            }
            assertPixels(target, second);
            assertEquals(4, shorts.position());
            assertEquals(8, shorts.limit());
            assertEquals(2, ints.position());
            assertEquals(4, floats.position());
            assertEquals(2, doubles.position());
            assertEquals(pbo, GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
        } finally {
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(pbo);
            GLStateManager.glBindTexture(target, 0);
            GLStateManager.glDeleteTextures(texture);
        }
    }

    private static void assertPixels(int target, ByteBuffer expected) {
        ByteBuffer actual = MemoryStack.stackGet().malloc(expected.remaining());
        GL11.glGetTexImage(target, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(expected, actual);
    }
}
