package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

/** Actual driver strides and buffer binding during a pixel transfer. */
record GlesPixelStore(boolean pack, int alignment, int rowLength, int skipRows, int skipPixels,
                      int imageHeight, int skipImages, int binding) {
    static GlesPixelStore capture(boolean pack, boolean layered) {
        int imageHeight = 0;
        int skipImages = 0;
        if (layered) {
            // ES has unpack image strides only. Desktop pack strides apply to the emulated layer reads.
            imageHeight = pack ? GLStateManager.ctx().pixelPackState.imageHeight() : GL11C.glGetInteger(GL12C.GL_UNPACK_IMAGE_HEIGHT);
            skipImages = pack ? GLStateManager.ctx().pixelPackState.skipImages() : GL11C.glGetInteger(GL12C.GL_UNPACK_SKIP_IMAGES);
        }
        return new GlesPixelStore(pack,
            GL11C.glGetInteger(pack ? GL11C.GL_PACK_ALIGNMENT : GL11C.GL_UNPACK_ALIGNMENT),
            GL11C.glGetInteger(pack ? GL11C.GL_PACK_ROW_LENGTH : GL11C.GL_UNPACK_ROW_LENGTH),
            GL11C.glGetInteger(pack ? GL11C.GL_PACK_SKIP_ROWS : GL11C.GL_UNPACK_SKIP_ROWS),
            GL11C.glGetInteger(pack ? GL11C.GL_PACK_SKIP_PIXELS : GL11C.GL_UNPACK_SKIP_PIXELS),
            imageHeight, skipImages,
            GL11C.glGetInteger(pack ? GL21C.GL_PIXEL_PACK_BUFFER_BINDING : GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING));
    }

    int target() {
        return pack ? GL21C.GL_PIXEL_PACK_BUFFER : GL21C.GL_PIXEL_UNPACK_BUFFER;
    }

    /** The last row ends at its final pixel even when earlier rows have alignment padding. */
    record Layout(long firstByte, long stride, long imageStride, long endByte) {
        int span() {
            return Math.toIntExact(endByte - firstByte);
        }
    }

    Layout layout(int width, int height, int depth, int format, int type) {
        if (width < 0 || height < 0 || depth < 0) throw new IllegalArgumentException("Negative pixel transfer dimensions");
        if (width == 0 || height == 0 || depth == 0) return new Layout(0, 0, 0, 0);
        final long bytes = pixelBytes(format, type);
        final long rowBytes = (rowLength == 0 ? width : rowLength) * bytes;
        final long stride = (rowBytes + alignment - 1) & -((long) alignment);
        final long imageStride = Math.multiplyExact(stride, imageHeight == 0 ? height : imageHeight);
        final long rowStart = Math.addExact(Math.multiplyExact(stride, skipRows), skipPixels * bytes);
        final long first = Math.addExact(rowStart, Math.multiplyExact(imageStride, skipImages));
        final long lastImage = Math.addExact(first, Math.multiplyExact(imageStride, depth - 1));
        final long last = Math.addExact(lastImage, Math.multiplyExact(stride, height - 1));
        return new Layout(first, stride, imageStride, Math.addExact(last, width * bytes));
    }

    static int pixelBytes(int format, int type) {
        final int packed = GLTypes.packedTexelBytes(type);
        return packed != 0 ? packed : components(format) * GLTypes.sizeBytes(type);
    }

    static int components(int format) {
        return switch (format) {
            case GL11C.GL_RED, GL30C.GL_RED_INTEGER, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_STENCIL_INDEX,
                 GL11.GL_ALPHA, GL11.GL_LUMINANCE -> 1;
            case GL30C.GL_RG, GL30C.GL_RG_INTEGER, GL11.GL_LUMINANCE_ALPHA -> 2;
            case GL11C.GL_RGB, GL12C.GL_BGR, GL30C.GL_RGB_INTEGER, GL30C.GL_BGR_INTEGER -> 3;
            case GL11C.GL_RGBA, GL12C.GL_BGRA, GL30C.GL_RGBA_INTEGER, GL30C.GL_BGRA_INTEGER -> 4;
            default -> throw new IllegalArgumentException("Unknown pixel format 0x" + Integer.toHexString(format));
        };
    }

    long address(Buffer pixels, long offset, Layout layout) {
        if (pixels != null) {
            if (!pixels.isDirect() || (pack && pixels.isReadOnly())) {
                throw new IllegalArgumentException("Pixel transfers require direct memory and writable readback buffers");
            }
            final int elementBytes = switch (pixels) {
                case ByteBuffer ignored -> Byte.BYTES;
                case ShortBuffer ignored -> Short.BYTES;
                case IntBuffer ignored -> Integer.BYTES;
                case FloatBuffer ignored -> Float.BYTES;
                case DoubleBuffer ignored -> Double.BYTES;
                default -> throw new IllegalArgumentException("Unsupported pixel buffer " + pixels.getClass().getName());
            };
            checkRange(0, layout.endByte(), (long) pixels.remaining() * elementBytes);
            return MemoryUtil.memAddress(pixels);
        }
        if (binding == 0) throw new IllegalStateException("A pixel buffer offset requires a bound PBO");
        checkRange(offset, layout.endByte(), GL32C.glGetBufferParameteri64(target(), GL15C.GL_BUFFER_SIZE));
        return offset;
    }

    private static void checkRange(long offset, long bytes, long capacity) {
        if (offset < 0 || bytes > capacity - offset) {
            throw new IllegalArgumentException("Pixel transfer requires " + bytes + " bytes at offset " + offset
                + ", available buffer size " + capacity);
        }
    }

    void useClientMemory(boolean enable) {
        if (binding != 0) GL15C.glBindBuffer(target(), enable ? 0 : binding);
    }

    void useTightRows(boolean enable) {
        if (alignment != 1) GL11C.glPixelStorei(pack ? GL11C.GL_PACK_ALIGNMENT : GL11C.GL_UNPACK_ALIGNMENT, enable ? 1 : alignment);
        if (rowLength != 0) GL11C.glPixelStorei(pack ? GL11C.GL_PACK_ROW_LENGTH : GL11C.GL_UNPACK_ROW_LENGTH, enable ? 0 : rowLength);
        if (skipRows != 0) GL11C.glPixelStorei(pack ? GL11C.GL_PACK_SKIP_ROWS : GL11C.GL_UNPACK_SKIP_ROWS, enable ? 0 : skipRows);
        if (skipPixels != 0) GL11C.glPixelStorei(pack ? GL11C.GL_PACK_SKIP_PIXELS : GL11C.GL_UNPACK_SKIP_PIXELS, enable ? 0 : skipPixels);
        if (!pack && imageHeight != 0) GL11C.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, enable ? 0 : imageHeight);
        if (!pack && skipImages != 0) GL11C.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, enable ? 0 : skipImages);
    }

    /** The view starts at the first transferred pixel and includes the gaps between rows. */
    ByteBuffer view(Buffer pixels, long address, Layout layout) {
        final long start = address + layout.firstByte();
        if (pixels != null) return MemoryUtil.memByteBuffer(start, layout.span());
        final int access = pack ? GL30C.GL_MAP_WRITE_BIT : GL30C.GL_MAP_READ_BIT;
        final ByteBuffer mapped = GL30C.glMapBufferRange(target(), start, layout.span(), access);
        if (mapped == null) throw new IllegalStateException("Failed to map pixel buffer " + binding);
        return mapped;
    }

    void releaseView(Buffer pixels) {
        if (pixels == null && !GL15C.glUnmapBuffer(target())) {
            throw new IllegalStateException("Pixel buffer " + binding + " was corrupted during transfer");
        }
    }
}
