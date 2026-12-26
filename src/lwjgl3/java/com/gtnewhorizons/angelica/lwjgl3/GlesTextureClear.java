package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Clears shader images on ES drivers without EXT_clear_texture. */
final class GlesTextureClear {
    private GlesTextureClear() {}

    static void clear(int texture, int level, int format, int pixelType, ByteBuffer data) {
        int target = GlesPixelTransfer.textureTarget(TextureInfoCache.INSTANCE.getInfo(texture).getTarget());
        int layers = layers(texture, target, level);
        int previous = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        boolean discard = GL11C.glIsEnabled(GL30C.GL_RASTERIZER_DISCARD);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer mask = stack.malloc(4);
            GL30C.glGetBooleani_v(GL11C.GL_COLOR_WRITEMASK, 0, mask);
            ByteBuffer value = stack.calloc(4 * Integer.BYTES);
            long address = MemoryUtil.memAddress(value);
            int framebuffer = GL30C.glGenFramebuffers();
            try {
                GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, framebuffer);
                if (scissor) GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
                if (discard) GL11C.glDisable(GL30C.GL_RASTERIZER_DISCARD);
                GL30C.glColorMaski(0, true, true, true, true);
                for (int layer = 0; layer < layers; layer++) {
                    attach(texture, target, level, layer);
                    int type = GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER,
                        GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE);
                    if (layer == 0 && data != null) {
                        int external = type == GL11C.GL_UNSIGNED_INT || type == GL11C.GL_INT ? GL30C.GL_RGBA_INTEGER : GL11C.GL_RGBA;
                        int externalType = external == GL30C.GL_RGBA_INTEGER ? type : GL11C.GL_FLOAT;
                        GlesPixelFormats.convert(format, pixelType, data.duplicate().order(ByteOrder.nativeOrder()), data.position(), 0,
                            external, externalType, value, 0, value.capacity(), 1, 1);
                    }
                    switch (type) {
                        case GL11C.GL_UNSIGNED_INT -> GL30C.nglClearBufferuiv(GL11C.GL_COLOR, 0, address);
                        case GL11C.GL_INT -> GL30C.nglClearBufferiv(GL11C.GL_COLOR, 0, address);
                        default -> GL30C.nglClearBufferfv(GL11C.GL_COLOR, 0, address);
                    }
                }
            } finally {
                GL30C.glColorMaski(0, mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0);
                if (discard) GL11C.glEnable(GL30C.GL_RASTERIZER_DISCARD);
                if (scissor) GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
                GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previous);
                GL30C.glDeleteFramebuffers(framebuffer);
            }
        }
    }

    private static int layers(int texture, int target, int level) {
        if (target == GL11C.GL_TEXTURE_2D) return 1;
        if (target == GL13C.GL_TEXTURE_CUBE_MAP) return 6;
        int previous = GL11C.glGetInteger(TextureTargets.bindingQuery(target));
        GL11C.glBindTexture(target, texture);
        try {
            return GL11C.glGetTexLevelParameteri(target, level, GL12C.GL_TEXTURE_DEPTH);
        } finally {
            GL11C.glBindTexture(target, previous);
        }
    }

    private static void attach(int texture, int target, int level, int layer) {
        if (target == GL11C.GL_TEXTURE_2D || target == GL13C.GL_TEXTURE_CUBE_MAP) {
            int face = target == GL13C.GL_TEXTURE_CUBE_MAP ? GL13C.GL_TEXTURE_CUBE_MAP_POSITIVE_X + layer : target;
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, face, texture, level);
        } else {
            GL30C.glFramebufferTextureLayer(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, texture, level, layer);
        }
        int status = GL30C.glCheckFramebufferStatus(GL30C.GL_DRAW_FRAMEBUFFER);
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Cannot clear texture " + texture + " layer " + layer
                + ", framebuffer status 0x" + Integer.toHexString(status));
        }
    }
}
