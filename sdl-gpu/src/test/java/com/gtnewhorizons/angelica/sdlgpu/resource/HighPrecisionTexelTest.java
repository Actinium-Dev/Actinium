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
    void normalizedRgConvertsExternalBgraFloats() {
        try (MemoryStack stack = MemoryStack.stackPush(); PixelUploadWorkspace uploads = new PixelUploadWorkspace()) {
            ByteBuffer source = stack.malloc(16);
            source.putFloat(0, -2f).putFloat(4, 4f).putFloat(8, 0.25f).putFloat(12, 0.5f);
            int storage = ResourceManager.mapTextureFormat(GL30.GL_RG16, 0, 0);
            ResourceManager.TextureMeta meta = new ResourceManager.TextureMeta(GL11.GL_TEXTURE_2D,
                GL30.GL_RG16, storage, 1, 1, 1, 1, 0);
            ByteBuffer result = uploads.prepare(GL12.GL_BGRA, GL11.GL_FLOAT, meta, source, 1, 1, 1, false, null);
            try {
                assertEquals(4, result.remaining());
                assertEquals(16384, Short.toUnsignedInt(result.getShort(0)));
                assertEquals(65535, Short.toUnsignedInt(result.getShort(2)));
            } finally {
                uploads.release(result, source);
            }
        }
    }
}
