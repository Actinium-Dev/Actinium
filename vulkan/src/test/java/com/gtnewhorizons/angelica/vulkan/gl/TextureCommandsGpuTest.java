package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.window.VulkanStart;
import net.minecraftforge.common.ForgeEarlyConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.system.MemoryStack;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class TextureCommandsGpuTest {

    @Test
    void roundTripsNamedTexturesOnTheVulkanDevice() {
        CompletableFuture.runAsync(TextureCommandsGpuTest::exerciseTextures,
            task -> MainThreadExecutor.start("Vulkan texture tests", task)).join();
    }

    private static void exerciseTextures() {
        ClientRenderThread.bind(Thread.currentThread());
        ForgeEarlyConfig.windowStartIconified = true;
        VulkanStart start = new VulkanStart();
        assertTrue(start.probe(), start::problem);
        try {
            start.register();
            Display.setDisplayMode(new DisplayMode(64, 64));
            Display.create(new PixelFormat());
            GLStateManager.initialize(GLSMInitConfig.builder().displaySize(Display.getWidth(), Display.getHeight()).build());
            BackendManager.RENDER_BACKEND.onFrameBegin();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                clearPartOfSecondArrayLayer(stack);
                copyIntoCubeFace(stack);
                clearNamedLine(stack);
                if (VulkanSession.engaged().caps.has(DeviceFeature.TEXTURE_COMPRESSION_BC)) {
                    int[] formats = new int[GLStateManager.glGetInteger(GL13.GL_NUM_COMPRESSED_TEXTURE_FORMATS)];
                    GLStateManager.glGetInteger(GL13.GL_COMPRESSED_TEXTURE_FORMATS, formats);
                    assertTrue(Arrays.stream(formats).anyMatch(f -> f == EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT));
                    readBackPartialBlocks(stack);
                    replaceCompressedArrayLayer(stack);
                    unpackCompressedBlocksFromBuffer(stack);
                }
            }
            BackendManager.RENDER_BACKEND.onFrameEnd();
            BackendManager.RENDER_BACKEND.awaitPresent();
        } finally {
            if (Display.isCreated()) Display.destroy();
            else start.close();
        }
    }

    private static void clearPartOfSecondArrayLayer(MemoryStack stack) {
        int texture = GLStateManager.glCreateTextures(GL30.GL_TEXTURE_2D_ARRAY);
        try {
            GLStateManager.glTextureStorage3D(texture, 2, GL11.GL_RGBA8, 8, 6, 2);
            ByteBuffer source = stack.malloc(96);
            for (int i = 0; i < 24; i++) source.putInt(i * 4, 1000 + i);
            GLStateManager.glTextureSubImage3D(texture, 1, 0, 0, 0, 4, 3, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, source);
            ByteBuffer color = stack.malloc(4).putInt(0, 0x10203040);
            GLStateManager.glClearTexSubImage(texture, 1, 1, 1, 1, 2, 2, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
            ByteBuffer result = stack.calloc(100).position(4);
            GLStateManager.glGetTextureImage(texture, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
            assertEquals(4, result.position());
            for (int i = 0; i < 24; i++) {
                boolean cleared = i >= 16 && (i % 4 == 1 || i % 4 == 2);
                assertEquals(cleared ? color.getInt(0) : source.getInt(i * 4), result.getInt(4 + i * 4), "texel " + i);
            }
        } finally {
            GLStateManager.glDeleteTextures(texture);
        }
    }

    private static void copyIntoCubeFace(MemoryStack stack) {
        int cube = GLStateManager.glCreateTextures(GL13.GL_TEXTURE_CUBE_MAP);
        try {
            BackendManager.RENDER_BACKEND.textureStorage2D(cube, 1, GL11.GL_RGBA8, 2, 2);
            ByteBuffer source = stack.malloc(96);
            for (int i = 0; i < 24; i++) source.putInt(4 * i, i + 1);
            GLStateManager.glTextureSubImage3D(cube, 0, 0, 0, 0, 2, 2, 6, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, source);
            GLStateManager.glClearColor(1.0f, 0.0f, 0.0f, 1.0f);
            GLStateManager.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLStateManager.glCopyTextureSubImage3D(cube, 0, 1, 1, 2, 0, 0, 1, 1);
            ByteBuffer copy = stack.calloc(96);
            GLStateManager.glGetTextureImage(cube, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, copy);
            source.put(44, (byte) 255).put(45, (byte) 0).put(46, (byte) 0).put(47, (byte) 255);
            assertEquals(source, copy);
        } finally {
            GLStateManager.glDeleteTextures(cube);
        }
    }

    private static void clearNamedLine(MemoryStack stack) {
        int texture = GLStateManager.glCreateTextures(GL11.GL_TEXTURE_1D);
        try {
            BackendManager.RENDER_BACKEND.textureStorage1D(texture, 2, GL11.GL_RGBA8, 8);
            ByteBuffer pixel = stack.malloc(4).putInt(0, 0x446688AA);
            GLStateManager.glClearTexSubImage(texture, 1, 0, 0, 0, 4, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            GLStateManager.glClearTexSubImage(texture, 1, 2, 0, 0, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null);
            ByteBuffer result = stack.calloc(16);
            GLStateManager.glGetTextureImage(texture, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
            for (int i = 0; i < 4; i++) assertEquals(i == 2 ? 0 : pixel.getInt(0), result.getInt(i * 4));
        } finally {
            GLStateManager.glDeleteTextures(texture);
        }
    }

    private static void unpackCompressedBlocksFromBuffer(MemoryStack stack) {
        int texture = GLStateManager.glGenTextures();
        int buffer = GLStateManager.glGenBuffers();
        try {
            ByteBuffer data = stack.malloc(24).putLong(0, 0x1234L).putLong(8, 0xBCDEF1L).putLong(16, 0x10123L);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLStateManager.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
            GLStateManager.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, data, GL15.GL_STATIC_DRAW);
            GLStateManager.glCompressedTexImage2D(GL11.GL_TEXTURE_2D, 0,
                EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT, 4, 4, 0, 16, 8L);
            ByteBuffer result = stack.calloc(16);
            GLStateManager.glGetCompressedTextureImage(texture, 0, result);
            assertEquals(data.position(8), result);
        } finally {
            GLStateManager.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GLStateManager.glDeleteBuffers(buffer);
            GLStateManager.glDeleteTextures(texture);
        }
    }

    private static void readBackPartialBlocks(MemoryStack stack) {
        int texture = GLStateManager.glGenTextures();
        try {
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            ByteBuffer data = stack.malloc(20).position(4);
            data.putLong(4, 0xF800L).putLong(12, 0x07E0L);
            GLStateManager.glCompressedTexImage2D(GL11.GL_TEXTURE_2D, 0,
                EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT1_EXT, 7, 3, 0, data);
            assertEquals(data.remaining(), GLStateManager.glGetTextureLevelParameteri(texture, 0, GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE));
            ByteBuffer result = stack.calloc(16);
            GLStateManager.glGetCompressedTexImage(GL11.GL_TEXTURE_2D, 0, result);
            assertEquals(data, result);
            ByteBuffer colors = stack.calloc(7 * 3 * 4);
            GLStateManager.glGetTextureImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, colors);
            for (int i = 0; i < 21; i++) {
                assertEquals(i % 7 < 4 ? 255 : 0, Byte.toUnsignedInt(colors.get(i * 4)));
                assertEquals(i % 7 < 4 ? 0 : 255, Byte.toUnsignedInt(colors.get(i * 4 + 1)));
            }
        } finally {
            GLStateManager.glDeleteTextures(texture);
        }
    }

    private static void replaceCompressedArrayLayer(MemoryStack stack) {
        int texture = GLStateManager.glCreateTextures(GL30.GL_TEXTURE_2D_ARRAY);
        try {
            int format = EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT;
            GLStateManager.glTextureStorage3D(texture, 2, format, 8, 8, 2);
            ByteBuffer expected = stack.malloc(32);
            for (int i = 0; i < expected.limit(); i++) expected.put(i, (byte) (i + 1));
            GLStateManager.glCompressedTextureSubImage3D(texture, 1, 0, 0, 0, 4, 4, 2, format, expected);
            expected.putInt(16, 0xAABBCCDD);
            GLStateManager.glCompressedTextureSubImage3D(texture, 1, 0, 0, 1, 4, 4, 1, format, expected.slice(16, 16));
            ByteBuffer result = stack.calloc(32);
            GLStateManager.glGetCompressedTextureImage(texture, 1, result);
            assertEquals(expected, result);
        } finally {
            GLStateManager.glDeleteTextures(texture);
        }
    }
}
