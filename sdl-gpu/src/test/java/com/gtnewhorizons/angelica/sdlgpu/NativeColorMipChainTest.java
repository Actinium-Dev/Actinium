package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeColorMipChainTest extends MipSamplingFixture {
    static Stream<Arguments> chains() {
        return Stream.of(
            Arguments.of(GL11.GL_TEXTURE_1D, 64, 1, 1),
            Arguments.of(GL11.GL_TEXTURE_2D, 64, 16, 1),
            Arguments.of(GL11.GL_TEXTURE_2D, 16, 64, 1),
            Arguments.of(GL30.GL_TEXTURE_2D_ARRAY, 64, 16, 3),
            Arguments.of(GL12.GL_TEXTURE_3D, 64, 16, 4),
            Arguments.of(GL12.GL_TEXTURE_3D, 4, 4, 16));
    }

    @ParameterizedTest
    @MethodSource("chains")
    void readsEveryGeneratedLevel(int target, int width, int height, int depth) {
        int id = texture(target);
        ByteBuffer pixels = pixels(width, height * depth, 0x2060A0FF);
        if (target == GL11.GL_TEXTURE_1D) {
            backend.texImage1D(target, 0, GL11.GL_RGBA8, width, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        } else if (target == GL11.GL_TEXTURE_2D) {
            backend.texImage2D(target, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        } else {
            backend.texImage3D(target, 0, GL11.GL_RGBA8, width, height, depth, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        }
        backend.generateMipmap(target);
        for (int level = 1; width > 1 || height > 1 || target == GL12.GL_TEXTURE_3D && depth > 1; level++) {
            width = Math.max(1, width / 2);
            height = Math.max(1, height / 2);
            if (target == GL12.GL_TEXTURE_3D) depth = Math.max(1, depth / 2);
            var actual = BufferUtils.createByteBuffer(width * height * depth * 4);
            backend.getTextureImage(id, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
            for (int offset = 0; offset < actual.capacity(); offset += 4) assertEquals(0x2060A0FF, actual.getInt(offset));
        }
    }

    @Test
    void oddDepthMipsSelectDistinctSourcePlanes() {
        int volume = texture(GL12.GL_TEXTURE_3D);
        int red = 0xff0000ff;
        int green = 0xff00ff00;
        int blue = 0xffff0000;
        int white = 0xffffffff;
        int black = 0xff000000;
        backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 4, 4, 5, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(4, 4, red, green, blue, white, black));
        backend.generateMipmap(GL12.GL_TEXTURE_3D);
        assertSlices(volume, 1, 2, red, blue);
        assertSlices(volume, 2, 1, red);
        assertSlices(volume, 0, 4, red, green, blue, white, black);
    }

    @Test
    void oddDepthMipsFilterWithinEachPlaneFromNonzeroBase() {
        int volume = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 5, GL11.GL_RGBA8, 8, 8, 18);
        backend.texParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        ByteBuffer source = BufferUtils.createByteBuffer(4 * 4 * 9 * Integer.BYTES);
        for (int z = 0; z < 9; z++) {
            for (int y = 0; y < 4; y++) {
                for (int x = 0; x < 4; x++) {
                    source.putInt(0xff000000 | z | (x % 2) * 0x8000 | (y % 2) * 0xc00000);
                }
            }
        }
        backend.texSubImage3D(GL12.GL_TEXTURE_3D, 1, 0, 0, 0, 4, 4, 9, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, source.flip());
        backend.generateMipmap(GL12.GL_TEXTURE_3D);
        assertSlices(volume, 2, 2, 0xff604000, 0xff604002, 0xff604004, 0xff604006);
        assertSlices(volume, 3, 1, 0xff604000, 0xff604004);
        assertSlices(volume, 4, 1, 0xff604000);
    }

    @Test
    void volumeMipsHalveDepthWhileArraysKeepEveryLayer() {
        int volume = texture(GL12.GL_TEXTURE_3D);
        backend.texParameteri(GL12.GL_TEXTURE_3D, GL14.GL_GENERATE_MIPMAP, GL11.GL_TRUE);
        ByteBuffer source = pixels(4, 4, 1, 1, 2, 2);
        backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 4, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, source);
        assertSlices(volume, 1, 2, 1, 2);

        int array = texture(GL30.GL_TEXTURE_2D_ARRAY);
        backend.texImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, GL11.GL_RGBA8, 4, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(4, 4, 1, 2, 3, 4));
        backend.generateMipmap(GL30.GL_TEXTURE_2D_ARRAY);
        assertSlices(array, 1, 2, 1, 2, 3, 4);
        backend.clearTexImage(array, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        assertSlices(array, 1, 2, 0, 0, 0, 0);
        assertSlices(array, 0, 4, 1, 2, 3, 4);
    }

    static Stream<Arguments> sliceTargets() {
        return Stream.of(
            Arguments.of(GL30.GL_TEXTURE_2D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY),
            Arguments.of(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_3D),
            Arguments.of(GL12.GL_TEXTURE_3D, GL30.GL_TEXTURE_2D_ARRAY),
            Arguments.of(GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D));
    }

    @ParameterizedTest
    @MethodSource("sliceTargets")
    void uploadCopyAndClearAddressTheRequestedSlices(int srcTarget, int dstTarget) {
        int src = texture(srcTarget);
        backend.texImage3D(srcTarget, 0, GL11.GL_RGBA8, 4, 4, 3, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(4, 4, 1, 2, 3));
        assertSlices(src, 0, 4, 1, 2, 3);
        backend.texSubImage3D(srcTarget, 0, 0, 0, 1, 4, 4, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(4, 4, 5, 6));
        assertSlices(src, 0, 4, 1, 5, 6);

        int dst = texture(dstTarget);
        backend.texImage3D(dstTarget, 0, GL11.GL_RGBA8, 4, 4, 3, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(4, 4, 7, 8, 9));
        backend.copyImageSubData(src, srcTarget, 0, 0, 0, 1, dst, dstTarget, 0, 0, 0, 0, 4, 4, 2);
        assertSlices(dst, 0, 4, 5, 6, 9);
        backend.clearTexImage(dst, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        assertSlices(dst, 0, 4, 0, 0, 0);
    }

    private static ByteBuffer pixels(int width, int height, int... colors) {
        ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * colors.length * 4);
        for (int color : colors) {
            for (int i = 0; i < width * height; i++) pixels.putInt(color);
        }
        return pixels.flip();
    }

    private void assertSlices(int id, int level, int side, int... colors) {
        ByteBuffer actual = BufferUtils.createByteBuffer(side * side * colors.length * 4);
        backend.getTextureImage(id, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
        for (int layer = 0; layer < colors.length; layer++) {
            for (int i = 0; i < side * side; i++) assertEquals(colors[layer], actual.getInt(4 * (layer * side * side + i)));
        }
    }
}
