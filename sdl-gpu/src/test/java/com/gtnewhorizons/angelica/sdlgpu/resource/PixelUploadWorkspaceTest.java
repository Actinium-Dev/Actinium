package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM;

class PixelUploadWorkspaceTest {
    @Test
    void singleChannelSlicesHonorDefaultRowAlignment() {
        final var store = new ContextState.PixelStoreState();
        final var meta = new ResourceManager.TextureMeta(GL12.GL_TEXTURE_3D, GL30.GL_R8,
            SDL_GPU_TEXTUREFORMAT_R8_UNORM, 1, 1, 2, 1, 0);
        final ByteBuffer source = MemoryUtilities.memCalloc(5);
        try (var workspace = new PixelUploadWorkspace()) {
            source.put(0, (byte) 11).put(4, (byte) 22);
            ByteBuffer pixels = workspace.prepare(GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, meta, source, 1, 1, 2, true, store);
            try {
                assertEquals(2, pixels.remaining());
                assertEquals(11, pixels.get(0));
                assertEquals(22, pixels.get(1));
            } finally {
                workspace.release(pixels, source);
            }
            source.limit(4);
            assertThrows(IllegalArgumentException.class, () -> workspace.prepare(
                GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, meta, source, 1, 1, 2, true, store));
        } finally {
            MemoryUtilities.memFree(source);
        }
    }

    @Test
    void paddedVolumeUsesTheLastTexelAsTheBufferBoundary() {
        final var store = new ContextState.PixelStoreState();
        store.unpackAlignment = 8;
        store.unpackRowLength = 3;
        store.unpackSkipPixels = 1;
        store.unpackSkipRows = 1;
        store.unpackImageHeight = 3;
        store.unpackSkipImages = 1;
        final var meta = new ResourceManager.TextureMeta(GL12.GL_TEXTURE_3D, GL11.GL_RGBA8,
            SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, 1, 2, 2, 1, 0);
        final ByteBuffer source = MemoryUtilities.memCalloc(140);
        try (var workspace = new PixelUploadWorkspace()) {
            source.position(4);
            source.putInt(72, 11).putInt(88, 22).putInt(120, 33).putInt(136, 44);
            assertEquals(source.remaining(), PixelOps.unpackedBytes(1, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, true, store));
            ByteBuffer pixels = workspace.prepare(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, meta, source, 1, 2, 2, true, store);
            try {
                assertEquals(11, pixels.getInt(0));
                assertEquals(22, pixels.getInt(4));
                assertEquals(33, pixels.getInt(8));
                assertEquals(44, pixels.getInt(12));
            } finally {
                workspace.release(pixels, source);
            }
            source.limit(source.limit() - 1);
            assertThrows(IllegalArgumentException.class, () -> workspace.prepare(
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, meta, source, 1, 2, 2, true, store));
        } finally {
            MemoryUtilities.memFree(source);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_RGBA, GL12.GL_BGRA})
    void nativePackedRevIntsUseWorkspaceWithoutChangingBufferMetadata(int format) {
        assumeTrue(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN);
        final IntBuffer integers = MemoryUtilities.memAllocInt(96);
        try (PixelUploadWorkspace workspace = new PixelUploadWorkspace()) {
            integers.position(2).limit(94);
            final ByteBuffer source = MemoryUtilities.memByteBuffer(integers);
            source.position(4);
            final int limit = source.limit();
            final ContextState.PixelStoreState unpack = new ContextState.PixelStoreState();
            unpack.unpackRowLength = 5;
            unpack.unpackAlignment = 8;
            unpack.unpackSkipRows = 1;
            unpack.unpackSkipPixels = 1;
            ByteBuffer previous = null;
            for (ByteOrder metadataOrder : new ByteOrder[] {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
                source.order(metadataOrder);
                for (int row = 0; row < 4; row++) {
                    for (int column = 0; column < 3; column++) {
                        final int red = 11 + row;
                        final int green = 23 + column;
                        final int blue = 47 + row + column;
                        final int pixel = (193 << 24) | green << 8
                            | (format == GL12.GL_BGRA ? red << 16 | blue : blue << 16 | red);
                        integers.put(10 + row * 6 + column, pixel);
                    }
                }
                final ByteBuffer converted = workspace.prepare(format, GL12.GL_UNSIGNED_INT_8_8_8_8_REV,
                    SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, 3, 4, unpack);
                try {
                    if (previous != null) assertSame(previous, converted);
                    assertEquals(4, source.position());
                    assertEquals(limit, source.limit());
                    assertSame(metadataOrder, source.order());
                    assertEquals(2, integers.position());
                    for (int row = 0; row < 4; row++) {
                        for (int column = 0; column < 3; column++) {
                            final int offset = (row * 3 + column) * 4;
                            assertEquals(11 + row, Byte.toUnsignedInt(converted.get(offset)));
                            assertEquals(23 + column, Byte.toUnsignedInt(converted.get(offset + 1)));
                            assertEquals(47 + row + column, Byte.toUnsignedInt(converted.get(offset + 2)));
                            assertEquals(193, Byte.toUnsignedInt(converted.get(offset + 3)));
                        }
                    }
                } finally {
                    workspace.release(converted, source);
                }
                previous = converted;
            }
            final int matching = format == GL12.GL_BGRA ? SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM
                : SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
            final ByteBuffer direct = workspace.prepare(format, GL12.GL_UNSIGNED_INT_8_8_8_8_REV,
                matching, source, 3, 4, null);
            assertSame(source, direct);
            workspace.release(direct, source);
        } finally {
            MemoryUtilities.memFree(integers);
        }
    }

    @Test
    void repeatedConversionsReuseStorageWhileRespectingChangedSourcePositionAndUnpack() {
        final ByteBuffer source = MemoryUtilities.memAlloc(192);
        try (PixelUploadWorkspace workspace = new PixelUploadWorkspace()) {
            final ContextState.PixelStoreState unpack = new ContextState.PixelStoreState();
            unpack.unpackRowLength = 5;
            unpack.unpackAlignment = 8;
            unpack.unpackSkipRows = 1;
            unpack.unpackSkipPixels = 1;
            ByteBuffer previous = null;
            for (int sourcePosition : new int[] {3, 9, 3}) {
                source.position(sourcePosition);
                final int base = sourcePosition + 24 + 4;
                for (int row = 0; row < 4; row++) {
                    for (int column = 0; column < 3; column++) {
                        final int offset = base + row * 24 + column * 4;
                        source.put(offset, (byte) (17 + row)).put(offset + 1, (byte) (31 + column))
                            .put(offset + 2, (byte) (57 + sourcePosition)).put(offset + 3, (byte) 211);
                    }
                }
                final ByteBuffer converted = workspace.prepare(GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE,
                    SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, 3, 4, unpack);
                try {
                    if (previous != null) assertSame(previous, converted);
                    assertEquals(sourcePosition, source.position());
                    assertEquals(3 * 4 * 4, converted.remaining());
                    for (int row = 0; row < 4; row++) {
                        for (int column = 0; column < 3; column++) {
                            final int offset = (row * 3 + column) * 4;
                            assertEquals(57 + sourcePosition, Byte.toUnsignedInt(converted.get(offset)));
                            assertEquals(31 + column, Byte.toUnsignedInt(converted.get(offset + 1)));
                            assertEquals(17 + row, Byte.toUnsignedInt(converted.get(offset + 2)));
                            assertEquals(211, Byte.toUnsignedInt(converted.get(offset + 3)));
                        }
                    }
                } finally {
                    workspace.release(converted, source);
                }
                previous = converted;
            }
        } finally {
            MemoryUtilities.memFree(source);
        }
    }

    @Test
    void directUploadReturnsSourceAndGrowthPreservesLaterConversionOwnership() {
        final ByteBuffer source = MemoryUtilities.memAlloc(128);
        try (PixelUploadWorkspace workspace = new PixelUploadWorkspace()) {
            source.position(8).limit(24);
            final ByteBuffer direct = workspace.prepare(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, 2, 2, null);
            assertSame(source, direct);
            workspace.release(direct, source);
            source.clear();
            for (int i = 0; i < source.capacity(); i++) source.put(i, (byte) (i * 7));
            for (int size : new int[] {1, 32, 2}) {
                final ByteBuffer converted = workspace.prepare(GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE,
                    SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, size, 1, null);
                try {
                    assertEquals(size * 4, converted.remaining());
                    for (int pixel = 0; pixel < size; pixel++) {
                        assertEquals(source.get(pixel * 4 + 2), converted.get(pixel * 4));
                        assertEquals(source.get(pixel * 4), converted.get(pixel * 4 + 2));
                    }
                } finally {
                    workspace.release(converted, source);
                }
            }
        } finally {
            MemoryUtilities.memFree(source);
        }
    }
}
