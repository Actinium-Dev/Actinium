package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM;

class PixelUploadTest {
    @Test
    void packedIntegerUploadSwizzlesAndClampsWithoutNormalizing() {
        try (PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
            source.putInt(0, 1 | (300 << 10) | (3 << 20) | (1 << 30));
            ByteBuffer actual = uploads.prepare(GL30.GL_BGRA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
                SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT, source, 1, 1, null);
            assertEquals(ByteBuffer.wrap(new byte[]{3, (byte) 255, 1, 1}), actual);
        }
    }

    @Test
    void packedNormalizedUploadUsesSourceFieldWidthsAndDestinationLayout() {
        try (PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
            source.put(0, (byte) 0xe0).limit(1);
            ByteBuffer actual = uploads.prepare(GL11.GL_RGB, GL12.GL_UNSIGNED_BYTE_3_3_2,
                SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, source, 1, 1, null);
            assertEquals(0xf800, Short.toUnsignedInt(actual.getShort(0)));

            source.clear().putShort(0, (short) 0xf05a).limit(2);
            actual = uploads.prepare(GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4,
                SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, source, 1, 1, null);
            assertEquals(1023 | (341 << 20) | (2 << 30), actual.getInt(0));
        }
    }

    @Test
    void matchingPackedUploadSwapsBytesAfterApplyingUnpackOffsets() {
        try (PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteOrder swapped = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
            ByteBuffer source = ByteBuffer.allocateDirect(25).order(swapped).position(5);
            source.putInt(17, 0x40100203).putInt(21, 0x80503402);
            ContextState.PixelStoreState store = new ContextState.PixelStoreState();
            store.unpackRowLength = 2;
            store.unpackSkipRows = 1;
            store.unpackSkipPixels = 1;
            store.unpackSwapBytes = true;
            ByteBuffer actual = uploads.prepare(GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
                SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, source, 1, 1, store);
            assertEquals(0x40100203, actual.getInt(0));
            assertEquals(5, source.position());
            assertEquals(25, source.limit());
        }
    }

    @Test
    void floatAlphaUploadFillsRgbWithOne() {
        try (PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).putFloat(0, 0.2f);
            ByteBuffer actual = uploads.prepare(GL11.GL_ALPHA, GL11.GL_FLOAT,
                SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, 1, 1, null);
            assertEquals(ByteBuffer.wrap(new byte[]{-1, -1, -1, 51}), actual);
        }
    }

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
