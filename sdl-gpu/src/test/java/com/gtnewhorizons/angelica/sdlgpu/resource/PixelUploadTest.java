package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;

class PixelUploadTest {
    @Test
    void fusedUnpackMatchesSeparateUnpackAndConversionAcrossRowsAndSlices() {
        final int[] formats = {GL11.GL_RGBA, GL12.GL_BGRA, GL11.GL_ALPHA, GL11.GL_LUMINANCE, GL11.GL_LUMINANCE_ALPHA};
        final int[] storageFormats = {SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM,
            SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM};
        for (int format : formats) {
            for (int storage : storageFormats) {
                if (storage == SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM
                    && format != GL11.GL_RGBA && format != GL12.GL_BGRA) continue;
                for (int alignment : new int[]{1, 2, 4, 8}) {
                    for (int depth : new int[]{1, 3}) {
                        final ContextState.PixelStoreState store = new ContextState.PixelStoreState();
                        store.unpackAlignment = alignment;
                        store.unpackRowLength = 7;
                        store.unpackSkipRows = 2;
                        store.unpackSkipPixels = 1;
                        comparePaths(format, GL11.GL_UNSIGNED_BYTE, storage, 3, 2 * depth, store);
                    }
                }
            }
        }
    }

    @Test
    void packedAndLegacySourceTypesKeepTheExistingConversionBytes() {
        final ContextState.PixelStoreState store = new ContextState.PixelStoreState();
        store.unpackAlignment = 8;
        store.unpackRowLength = 7;
        store.unpackSkipPixels = 2;
        store.unpackSkipRows = 1;
        comparePaths(GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
            SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, 3, 4, store);
        comparePaths(GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV,
            SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, 3, 4, store);
        for (int format : new int[]{GL11.GL_ALPHA, GL11.GL_LUMINANCE, GL11.GL_LUMINANCE_ALPHA}) {
            comparePaths(format, GL11.GL_UNSIGNED_SHORT, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, 3, 4, store);
        }
    }

    @Test
    void defaultMatchingFormatKeepsCallerBufferOwnershipAndBounds() {
        final ByteBuffer source = MemoryUtilities.memAlloc(32);
        try {
            source.position(8).limit(24);
            assertSame(source, PixelOps.prepareUploadBuffer(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, 2, 2, new ContextState.PixelStoreState()));
            assertEquals(8, source.position());
            assertEquals(24, source.limit());
        } finally {
            MemoryUtilities.memFree(source);
        }
    }

    private static void comparePaths(int format, int type, int storage, int width, int height,
        ContextState.PixelStoreState store) {
        final int stride = PixelOps.alignedRowStride(store.unpackRowLength, PixelOps.glPixelSize(format, type), store.unpackAlignment);
        final ByteBuffer source = MemoryUtilities.memAlloc(5 + (store.unpackSkipRows + height) * stride);
        ByteBuffer unpacked = null;
        ByteBuffer expected = null;
        ByteBuffer actual = null;
        try {
            for (int i = 0; i < source.capacity(); i++) source.put(i, (byte) (i * 37 + i / 11));
            source.position(5);
            unpacked = PixelOps.applyUnpackPixelStore(source, width, height, format, type, store);
            expected = PixelOps.prepareUploadBuffer(format, type, storage, unpacked, width, height);
            actual = PixelOps.prepareUploadBuffer(format, type, storage, source, width, height, store);
            assertEquals(expected, actual, "format=" + format + ", type=" + type + ", storage=" + storage
                + ", alignment=" + store.unpackAlignment + ", height=" + height);
            assertEquals(5, source.position());
            assertEquals(source.capacity(), source.limit());
        } finally {
            if (actual != null && actual != source) MemoryUtilities.memFree(actual);
            if (expected != null && expected != unpacked) MemoryUtilities.memFree(expected);
            if (unpacked != null && unpacked != source) MemoryUtilities.memFree(unpacked);
            MemoryUtilities.memFree(source);
        }
    }
}
