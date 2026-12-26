package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.GLESFormatRemap;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.lwjgl3.GlesPixelStore.Layout;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.system.MemoryUtil;

import java.lang.ref.Reference;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.util.Objects;

/** Translates desktop pixel transfers to the shared GL entry points available on GLES 3.2. */
final class GlesPixelTransfer {
    private GlesPixelTransfer() {}

    // SPIRV-Cross emits sampler1D and image1D as one-row 2D textures in ESSL.
    static int textureTarget(int target) {
        return target == GL11C.GL_TEXTURE_1D ? GL11C.GL_TEXTURE_2D : target;
    }

    static void texImage2D(int target, int level, int internalFormat, int width, int height, int border,
                           int format, int type, Buffer pixels) {
        image(target, level, internalFormat, width, height, 1, border, format, type, pixels, 0, pixels == null);
    }

    static void texImage2D(int target, int level, int internalFormat, int width, int height, int border,
                           int format, int type, long pixelBufferOffset) {
        image(target, level, internalFormat, width, height, 1, border, format, type, null, pixelBufferOffset, isAllocation(pixelBufferOffset));
    }

    static void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border,
                           int format, int type, Buffer pixels) {
        image(target, level, internalFormat, width, height, depth, border, format, type, pixels, 0, pixels == null);
    }

    static void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border,
                           int format, int type, long pixelBufferOffset) {
        image(target, level, internalFormat, width, height, depth, border, format, type, null, pixelBufferOffset, isAllocation(pixelBufferOffset));
    }

    private static boolean isAllocation(long offset) {
        return offset == 0 && GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING) == 0;
    }

    private static boolean layered(int target) {
        return target == GL12C.GL_TEXTURE_3D || target == GL30C.GL_TEXTURE_2D_ARRAY || target == GL40C.GL_TEXTURE_CUBE_MAP_ARRAY;
    }

    private static void image(int target, int level, int internalFormat, int width, int height, int depth, int border,
                              int format, int type, Buffer pixels, long offset, boolean allocate) {
        final int storage = GLESFormatRemap.storage(internalFormat, type);
        Upload image = (external, dataType, pointer) -> {
            if (layered(target)) {
                GL12C.nglTexImage3D(target, level, storage, width, height, depth, border, external, dataType, pointer);
            } else {
                GL11C.nglTexImage2D(target, level, storage, width, height, border, external, dataType, pointer);
            }
        };
        if (allocate) {
            final int external = GlesPixelFormats.allocationFormat(storage, format);
            final int dataType = GlesPixelFormats.allocationType(storage, GLESFormatRemap.remapPixelType(format, type));
            final GlesPixelStore store = GlesPixelStore.capture(false, false);
            store.useClientMemory(true);
            try {
                image.submit(external, dataType, MemoryUtil.NULL);
            } finally {
                store.useClientMemory(false);
            }
        } else {
            upload(target, width, height, depth, format, type, pixels, offset, storage, image);
        }
    }

    static void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height,
                              int format, int type, Buffer pixels) {
        subImage(target, level, xoffset, yoffset, width, height, format, type, Objects.requireNonNull(pixels), 0);
    }

    static void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height,
                              int format, int type, long pixelBufferOffset) {
        subImage(target, level, xoffset, yoffset, width, height, format, type, null, pixelBufferOffset);
    }

    private static void subImage(int target, int level, int xoffset, int yoffset, int width, int height,
                                 int format, int type, Buffer pixels, long offset) {
        int storage = GL11C.glGetTexLevelParameteri(target, level, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
        upload(target, width, height, 1, format, type, pixels, offset, storage,
            (external, dataType, pointer) -> GL11C.nglTexSubImage2D(target, level, xoffset, yoffset, width,
                height, external, dataType, pointer));
    }

    static void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height,
                              int depth, int format, int type, Buffer pixels) {
        texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, Objects.requireNonNull(pixels), 0);
    }

    static void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height,
                              int depth, int format, int type, long pixelBufferOffset) {
        texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, null, pixelBufferOffset);
    }

    private static void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height,
                                      int depth, int format, int type, Buffer pixels, long offset) {
        int storage = GL11C.glGetTexLevelParameteri(target, level, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
        upload(target, width, height, depth, format, type, pixels, offset, storage,
            (external, dataType, pointer) -> GL12C.nglTexSubImage3D(target, level, xoffset, yoffset, zoffset, width,
                height, depth, external, dataType, pointer));
    }

    /** A converted upload supplies the driver with the layout of the temporary image. */
    @FunctionalInterface
    private interface Upload {
        void submit(int format, int type, long pointer);
    }

    private static void upload(int target, int width, int height, int depth, int format, int type, Buffer pixels,
                               long offset, int storage, Upload upload) {
        final int dataType = GLESFormatRemap.remapPixelType(format, type);
        final GlesPixelStore store = GlesPixelStore.capture(false, layered(target));
        final Layout layout = store.layout(width, height, depth, format, dataType);
        final long address = store.address(pixels, offset, layout);
        final int external = GlesPixelFormats.allocationFormat(storage, format);
        final int externalType = GlesPixelFormats.uploadType(storage, dataType);
        final boolean convert = format != external || dataType != externalType;
        final boolean client = pixels != null || convert;
        ByteBuffer converted = null;
        try {
            if (convert && layout.endByte() != 0) {
                int rowBytes = Math.multiplyExact(width, GlesPixelStore.pixelBytes(external, externalType));
                int layerBytes = Math.multiplyExact(rowBytes, height);
                converted = MemoryUtil.memAlloc(Math.multiplyExact(layerBytes, depth));
                final ByteBuffer source = store.view(pixels, address, layout);
                try {
                    for (int layer = 0; layer < depth; layer++) {
                        GlesPixelFormats.convert(format, dataType, source, Math.toIntExact(layer * layout.imageStride()), layout.stride(),
                            external, externalType, converted, layer * layerBytes, rowBytes, width, height);
                    }
                } finally {
                    store.releaseView(pixels);
                }
            }
            if (client) store.useClientMemory(true);
            if (convert) store.useTightRows(true);
            upload.submit(external, externalType, convert ? MemoryUtil.memAddressSafe(converted) : address);
        } finally {
            if (convert) store.useTightRows(false);
            if (client) store.useClientMemory(false);
            MemoryUtil.memFree(converted);
            Reference.reachabilityFence(pixels);
        }
    }

    static void readPixels(int x, int y, int width, int height, int format, int type, Buffer pixels) {
        readPixels(x, y, width, height, format, type, Objects.requireNonNull(pixels), 0);
    }

    static void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        readPixels(x, y, width, height, format, type, null, pixelBufferOffset);
    }

    private static void readPixels(int x, int y, int width, int height, int format, int type,
                                   Buffer pixels, long offset) {
        final int dataType = GLESFormatRemap.remapPixelType(format, type);
        final GlesPixelStore store = GlesPixelStore.capture(true, false);
        final Layout layout = store.layout(width, height, 1, format, dataType);
        final long address = store.address(pixels, offset, layout);
        readPixels(x, y, width, height, format, dataType, pixels, address, store, layout);
    }

    private static void readPixels(int x, int y, int width, int height, int format, int dataType,
                                   Buffer pixels, long address, GlesPixelStore store, Layout layout) {
        if (layout.endByte() == 0) return;
        try {
            if (format != GL11C.GL_DEPTH_COMPONENT && format != GL11C.GL_STENCIL_INDEX && format != GL30C.GL_DEPTH_STENCIL) {
                int attachment = GL11C.glGetInteger(GL11C.GL_READ_BUFFER);
                if (attachment == GL11C.GL_NONE) throw new IllegalStateException("No color attachment selected for readback");
                int nativeType = readType(attachment);
                boolean integer = nativeType == GL11C.GL_UNSIGNED_INT || nativeType == GL11C.GL_INT;
                int nativeFormat = integer ? GL30C.GL_RGBA_INTEGER : GL11C.GL_RGBA;
                if (format != nativeFormat || dataType != nativeType) {
                    readConverted(x, y, width, height, nativeFormat, nativeType, format, dataType, pixels, address, store, layout);
                    return;
                }
            }
            if (pixels != null) store.useClientMemory(true);
            try {
                GL11C.nglReadPixels(x, y, width, height, format, dataType, address + store.skipImages() * layout.imageStride());
            } finally {
                if (pixels != null) store.useClientMemory(false);
            }
        } finally {
            Reference.reachabilityFence(pixels);
        }
    }

    // ES guarantees a matching RGBA read type for each class of color attachment.
    private static int readType(int attachment) {
        int component = GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_READ_FRAMEBUFFER, attachment,
            GL30C.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE);
        return switch (component) {
            case GL11C.GL_UNSIGNED_INT, GL11C.GL_INT, GL11C.GL_FLOAT -> component;
            default -> GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_READ_FRAMEBUFFER, attachment,
                GL30C.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE) == 10 ? GL12C.GL_UNSIGNED_INT_2_10_10_10_REV : GL11C.GL_UNSIGNED_BYTE;
        };
    }

    private static void readConverted(int x, int y, int width, int height, int nativeFormat, int nativeType,
                                      int format, int type, Buffer pixels, long address, GlesPixelStore store, Layout layout) {
        int rowBytes = Math.multiplyExact(width, GlesPixelStore.pixelBytes(nativeFormat, nativeType));
        ByteBuffer source = MemoryUtil.memAlloc(Math.multiplyExact(rowBytes, height));
        try {
            store.useClientMemory(true);
            try {
                store.useTightRows(true);
                GL11C.glReadPixels(x, y, width, height, nativeFormat, nativeType, source);
            } finally {
                store.useTightRows(false);
                store.useClientMemory(false);
            }
            ByteBuffer destination = store.view(pixels, address, layout);
            try {
                GlesPixelFormats.convert(nativeFormat, nativeType, source, 0, rowBytes, format, type,
                    destination, 0, layout.stride(), width, height);
            } finally {
                store.releaseView(pixels);
            }
        } finally {
            MemoryUtil.memFree(source);
        }
    }

    static void getTexImage(int target, int level, int format, int type, Buffer pixels) {
        getTexImage(target, level, format, type, Objects.requireNonNull(pixels), 0);
    }

    static void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        getTexImage(target, level, format, type, null, pixelBufferOffset);
    }

    private static void getTexImage(int target, int level, int format, int type, Buffer pixels, long offset) {
        target = textureTarget(target);
        boolean layered = layered(target);
        if (!layered && target != GL11C.GL_TEXTURE_2D && TextureTargets.bindingTarget(target) == target) {
            throw new UnsupportedOperationException("Unsupported glGetTexImage target 0x" + Integer.toHexString(target));
        }
        final int texture = GL11C.glGetInteger(TextureTargets.bindingQuery(target));
        if (texture == 0) throw new IllegalStateException("glGetTexImage requires a bound texture");
        final int width = GL11C.glGetTexLevelParameteri(target, level, GL11C.GL_TEXTURE_WIDTH);
        final int height = GL11C.glGetTexLevelParameteri(target, level, GL11C.GL_TEXTURE_HEIGHT);
        final int depth = layered ? GL11C.glGetTexLevelParameteri(target, level, GL12C.GL_TEXTURE_DEPTH) : 1;
        if (width == 0 || height == 0 || depth == 0) return;
        final int dataType = GLESFormatRemap.remapPixelType(format, type);
        final GlesPixelStore store = GlesPixelStore.capture(true, layered);
        final long address = store.address(pixels, offset, store.layout(width, height, depth, format, dataType));
        final Layout slice = store.layout(width, height, 1, format, dataType);

        final int attachment = switch (format) {
            case GL11C.GL_DEPTH_COMPONENT -> GL30C.GL_DEPTH_ATTACHMENT;
            case GL11C.GL_STENCIL_INDEX -> GL30C.GL_STENCIL_ATTACHMENT;
            case GL30C.GL_DEPTH_STENCIL -> GL30C.GL_DEPTH_STENCIL_ATTACHMENT;
            default -> GL30C.GL_COLOR_ATTACHMENT0;
        };
        final int previous = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        final int framebuffer = GL30C.glGenFramebuffers();
        try {
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
            GL11C.glReadBuffer(attachment == GL30C.GL_COLOR_ATTACHMENT0 ? attachment : GL11C.GL_NONE);
            for (int layer = 0; layer < depth; layer++) {
                if (layered) {
                    GL30C.glFramebufferTextureLayer(GL30C.GL_READ_FRAMEBUFFER, attachment, texture, level, layer);
                } else {
                    GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, attachment, target, texture, level);
                }
                final int status = GL30C.glCheckFramebufferStatus(GL30C.GL_READ_FRAMEBUFFER);
                if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Incomplete read framebuffer for texture " + texture
                        + " at level " + level + ", layer " + layer + ", status 0x" + Integer.toHexString(status));
                }
                readPixels(0, 0, width, height, format, dataType, pixels, address + layer * slice.imageStride(), store, slice);
            }
        } finally {
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, previous);
            GL30C.glDeleteFramebuffers(framebuffer);
        }
    }
}
