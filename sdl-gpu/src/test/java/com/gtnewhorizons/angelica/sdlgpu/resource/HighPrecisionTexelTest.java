package com.gtnewhorizons.angelica.sdlgpu.resource;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HighPrecisionTexelTest {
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
