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
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COLOR_TARGET;

class NativeColorMipChainTest extends MipSamplingFixture {
    static Stream<Arguments> chains() {
        return Stream.of(
            Arguments.of(GL11.GL_TEXTURE_1D, 64, 1, 1),
            Arguments.of(GL11.GL_TEXTURE_2D, 64, 16, 1),
            Arguments.of(GL11.GL_TEXTURE_2D, 16, 64, 1),
            Arguments.of(GL30.GL_TEXTURE_2D_ARRAY, 64, 16, 3),
            Arguments.of(GL12.GL_TEXTURE_3D, 8, 8, 1),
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
    void oneDimensionalArrayPreservesEveryLayerAboveTheBaseLevel() {
        int id = texture(GL30.GL_TEXTURE_1D_ARRAY);
        backend.texStorage2D(GL30.GL_TEXTURE_1D_ARRAY, 4, GL11.GL_RGBA8, 8, 3);
        backend.texSubImage2D(GL30.GL_TEXTURE_1D_ARRAY, 0, 0, 0, 8, 3, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(8, 1, 4, 5, 6));
        backend.texSubImage2D(GL30.GL_TEXTURE_1D_ARRAY, 1, 0, 0, 4, 3, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(4, 1, 1, 2, 3));
        backend.texParameteri(GL30.GL_TEXTURE_1D_ARRAY, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        backend.generateMipmap(GL30.GL_TEXTURE_1D_ARRAY);
        assertSlices(id, 3, 1, 1, 2, 3);
        var base = BufferUtils.createByteBuffer(8 * 3 * Integer.BYTES);
        backend.getTextureImage(id, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, base);
        assertEquals(pixels(8, 1, 4, 5, 6), base);
    }

    @Test
    void interiorVolumeMipsUseValidDepthSlicesAndPreserveLevelsOutsideTheRange() {
        int target = GL12.GL_TEXTURE_3D;
        int volume = texture(target);
        backend.texStorage3D(target, 4, GL11.GL_RGBA8, 8, 8, 8);
        backend.texSubImage3D(target, 0, 0, 0, 0, 8, 8, 8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(8, 8, 3, 3, 3, 3, 3, 3, 3, 3));
        backend.texSubImage3D(target, 1, 0, 0, 0, 4, 4, 4, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(4, 4, 4, 4, 5, 5));
        backend.texSubImage3D(target, 3, 0, 0, 0, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(1, 1, 6));
        backend.texParameteri(target, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        backend.texParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, 2);
        backend.generateMipmap(target);
        assertSlices(volume, 0, 8, 3, 3, 3, 3, 3, 3, 3, 3);
        assertSlices(volume, 1, 4, 4, 4, 5, 5);
        assertSlices(volume, 2, 2, 4, 5);
        assertSlices(volume, 3, 1, 6);
        if (SDLGPUGate.device().isVulkan()) {
            // SDL creates out-of-range attachment views even when a driver accepts the texture.
            assertEquals(0, backend.getResourceManager().getTextureMeta(volume).usage() & SDL_GPU_TEXTUREUSAGE_COLOR_TARGET);
        }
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
