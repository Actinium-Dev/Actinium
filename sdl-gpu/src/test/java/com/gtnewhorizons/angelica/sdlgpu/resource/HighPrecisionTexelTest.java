package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class HighPrecisionTexelTest {
    @Test
    void rgba16BatchExcludesFollowingTexelsAndPreservesSourceRange() {
        try (MemoryStack stack = MemoryStack.stackPush(); PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = stack.malloc(48);
            for (int i = 0; i < source.capacity(); i++) source.put(i, (byte) i);
            source.position(8);
            int storage = ResourceManager.mapTextureFormat(GL11.GL_RGBA16, 0, 0);
            ByteBuffer batch = uploads.prepare(GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, storage, source, 2, 2, null);
            try {
                assertEquals(source.slice(8, 32), batch);
                assertEquals(8, source.position());
                assertEquals(48, source.limit());
            } finally {
                uploads.release(batch, source);
            }
            source.limit(40);
            assertSame(source, uploads.prepare(GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, storage, source, 2, 2, null));
        }
    }

    @Test
    void emptyRgba16UploadIgnoresSkippedRowsBeyondTheSource() {
        try (MemoryStack stack = MemoryStack.stackPush(); PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            var store = new ContextState.PixelStoreState();
            store.unpackSkipRows = 1;
            ByteBuffer source = stack.malloc(8);
            int storage = ResourceManager.mapTextureFormat(GL11.GL_RGBA16, 0, 0);
            ByteBuffer empty = uploads.prepare(GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, storage, source, 2, 0, store);
            try {
                assertEquals(0, empty.remaining());
            } finally {
                uploads.release(empty, source);
            }
        }
    }

    @Test
    void rgba16VolumeSkipsRowAndImagePadding() {
        try (MemoryStack stack = MemoryStack.stackPush(); PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            var store = new ContextState.PixelStoreState();
            store.unpackRowLength = 2;
            store.unpackImageHeight = 3;
            store.unpackSkipPixels = 1;
            int storage = ResourceManager.mapTextureFormat(GL11.GL_RGBA16, 0, 0);
            var meta = new ResourceManager.TextureMeta(GL12.GL_TEXTURE_3D, GL11.GL_RGBA16, storage, 1, 2, 2, 1, 0);
            ByteBuffer source = stack.calloc(80);
            source.putLong(8, 11).putLong(24, 22).putLong(56, 33).putLong(72, 44);
            ByteBuffer packed = uploads.prepare(GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, meta, source, 1, 2, 2, true, store);
            try {
                assertEquals(stack.malloc(32).putLong(11).putLong(22).putLong(33).putLong(44).flip(), packed);
            } finally {
                uploads.release(packed, source);
            }
        }
    }

    @Test
    void expandThreeHalfWordsWithoutRoundingTheMantissa() {
        try (MemoryStack stack = MemoryStack.stackPush(); PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = stack.malloc(6);
            source.putShort(0, (short) 0x3c01).putShort(2, (short) 0x4002).putShort(4, (short) 0xbc03);
            int storage = ResourceManager.mapTextureFormat(GL30.GL_RGB16F, 0, 0);
            assertEquals(8, PixelOps.sdlFormatTexelBytes(storage));
            ByteBuffer result = uploads.prepare(GL11.GL_RGB, GL30.GL_HALF_FLOAT, storage, source, 1, 1, null);
            try {
                assertEquals(8, result.remaining());
                for (int i = 0; i < 6; i += 2) assertEquals(source.getShort(i), result.getShort(i));
                assertEquals(0x3c00, result.getShort(6));
            } finally {
                uploads.release(result, source);
            }
        }
    }

    @Test
    void normalizedRgAndPromotedRgbConvertExternalBgraFloatsIndependently() {
        try (MemoryStack stack = MemoryStack.stackPush(); PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = stack.malloc(16);
            source.putFloat(0, -2f).putFloat(4, 4f).putFloat(8, 0.25f).putFloat(12, 0.5f);
            for (int internalFormat : new int[]{GL30.GL_RG16, GL30.GL_RGB16F, GL30.GL_RGBA16F}) {
                int storage = ResourceManager.mapTextureFormat(internalFormat, 0, 0);
                ResourceManager.TextureMeta meta = new ResourceManager.TextureMeta(GL11.GL_TEXTURE_2D,
                    internalFormat, storage, 1, 1, 1, 1, 0);
                ByteBuffer result = uploads.prepare(GL12.GL_BGRA, GL11.GL_FLOAT, meta, source, 1, 1, 1, false, null);
                try {
                    if (internalFormat == GL30.GL_RG16) {
                        assertEquals(4, result.remaining());
                        assertEquals(16384, Short.toUnsignedInt(result.getShort(0)));
                        assertEquals(65535, Short.toUnsignedInt(result.getShort(2)));
                    } else {
                        assertEquals(0.25f, Float.float16ToFloat(result.getShort(0)));
                        assertEquals(4f, Float.float16ToFloat(result.getShort(2)));
                        assertEquals(-2f, Float.float16ToFloat(result.getShort(4)));
                        assertEquals(internalFormat == GL30.GL_RGB16F ? 1f : 0.5f, Float.float16ToFloat(result.getShort(6)));
                    }
                } finally {
                    uploads.release(result, source);
                }
            }
        }
    }
}
