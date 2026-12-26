package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeIntegerMipmapTest extends MipSamplingFixture {
    private static final int TARGET = GL11.GL_TEXTURE_2D;

    @Test
    void regeneratesMutableChainFromUpdatedBase() {
        int id = texture(TARGET);
        var pixels = BufferUtils.createByteBuffer(16 * 4 * 4);
        for (int i = 0; i < 64; i++) pixels.putInt(0x80000000 + i);
        backend.texImage2D(TARGET, 0, GL30.GL_R32UI, 16, 4, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixels.flip());
        backend.generateMipmap(TARGET);
        var result = BufferUtils.createByteBuffer(8 * 2 * 4);
        backend.getTextureImage(id, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, result);
        assertEquals(pixels.getInt(17 * 4), result.getInt(0));
        backend.getTextureImage(id, 4, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, result.clear());
        assertEquals(pixels.getInt(63 * 4), result.getInt(0));
        pixels.putInt(63 * 4, 0xfedcba98);
        backend.texSubImage2D(TARGET, 0, 0, 0, 16, 4, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixels);
        backend.generateTextureMipmap(id);
        backend.getTextureImage(id, 4, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, result.clear());
        assertEquals(0xfedcba98, result.getInt(0));
    }

    static Stream<Arguments> formats() {
        return Stream.of(
            Arguments.of(GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT),
            Arguments.of(GL30.GL_RG16I, GL30.GL_RG_INTEGER, GL11.GL_SHORT),
            Arguments.of(GL30.GL_RGBA8I, GL30.GL_RGBA_INTEGER, GL11.GL_BYTE));
    }

    @ParameterizedTest
    @MethodSource("formats")
    void selectsTexelCentersWithinMipRange(int format, int external, int type) {
        int id = texture(TARGET);
        backend.texStorage2D(TARGET, 6, format, 38, 14);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 4);
        var pixels = BufferUtils.createByteBuffer(19 * 7 * 4);
        for (int i = 0; i < 19 * 7; i++) pixels.putInt(0x8123ff00 | i);
        backend.texSubImage2D(TARGET, 1, 0, 0, 19, 7, external, type, pixels.flip());
        var tail = BufferUtils.createByteBuffer(4).putInt(0x76543210).flip();
        backend.texSubImage2D(TARGET, 5, 0, 0, 1, 1, external, type, tail);
        backend.generateMipmap(TARGET);
        // The center of the middle 9x3 texel maps to (9, 3) in the 19x7 base.
        var result = BufferUtils.createByteBuffer(9 * 3 * 4);
        backend.getTextureImage(id, 2, external, type, result);
        assertEquals(pixels.getInt(66 * 4), result.getInt(13 * 4));
        backend.getTextureImage(id, 3, external, type, result.clear());
        assertEquals(pixels.getInt(60 * 4), result.getInt(0));
        backend.getTextureImage(id, 4, external, type, result.clear());
        assertEquals(pixels.getInt(64 * 4), result.getInt(0));
        assertEquals(pixels.getInt(72 * 4), result.getInt(4));
        backend.getTextureImage(id, 5, external, type, result.clear());
        assertEquals(tail.getInt(0), result.getInt(0));
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 5);
        backend.generateTextureMipmap(id);
        backend.getTextureImage(id, 5, external, type, result.clear());
        assertEquals(pixels.getInt(72 * 4), result.getInt(0));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }
}
