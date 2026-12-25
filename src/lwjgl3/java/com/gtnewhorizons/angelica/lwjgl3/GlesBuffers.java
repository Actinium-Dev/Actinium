package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.system.MemoryUtil;

import java.lang.ref.Reference;
import java.nio.Buffer;
import java.nio.ByteBuffer;

/** Implements desktop buffer operations using GLES range mappings. */
final class GlesBuffers {
    private GlesBuffers() {}

    static long size(int target) {
        return GL32C.glGetBufferParameteri64(target, GL15C.GL_BUFFER_SIZE);
    }

    static ByteBuffer map(int target, int access, long length, ByteBuffer previous) {
        int flags = switch (access) {
            case GL15C.GL_READ_ONLY -> GL30C.GL_MAP_READ_BIT;
            case GL15C.GL_WRITE_ONLY -> GL30C.GL_MAP_WRITE_BIT;
            case GL15C.GL_READ_WRITE -> GL30C.GL_MAP_READ_BIT | GL30C.GL_MAP_WRITE_BIT;
            default -> throw new IllegalArgumentException("Unknown buffer access 0x" + Integer.toHexString(access));
        };
        return GL30C.glMapBufferRange(target, 0, length, flags, previous);
    }

    static int usage(int flags) {
        if ((flags & (GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT)) != 0) {
            throw new UnsupportedOperationException("Persistent mapping requires buffer storage support");
        }
        return (flags & GL44C.GL_DYNAMIC_STORAGE_BIT) != 0 ? GL15C.GL_DYNAMIC_DRAW : GL15C.GL_STATIC_DRAW;
    }

    static void read(int target, long offset, Buffer data, int elementBytes) {
        if (!data.isDirect() || data.isReadOnly()) {
            throw new IllegalArgumentException("Buffer readback requires writable direct memory");
        }
        long bytes = (long) data.remaining() * elementBytes;
        if (bytes == 0) return;
        long source = mapRange(target, offset, bytes, GL30C.GL_MAP_READ_BIT);
        try {
            MemoryUtil.memCopy(source, MemoryUtil.memAddress(data), bytes);
        } finally {
            Reference.reachabilityFence(data);
            unmap(target);
        }
    }

    static void clear(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer value) {
        if (size == 0) return;
        int packed = GLTypes.packedTexelBytes(type);
        int texelSize = packed != 0 ? packed : GlesPixelStore.components(format) * GLTypes.sizeBytes(type);
        if (value != null && (value.remaining() < texelSize || !value.isDirect())) {
            throw new IllegalArgumentException("Buffer clear requires a complete texel in direct memory");
        }
        if (value != null && (format != GlesPixelFormats.allocationFormat(internalFormat, format)
                || type != GlesPixelFormats.allocationType(internalFormat, type))) {
            throw new UnsupportedOperationException("Buffer clear requires matching texel and storage formats");
        }
        if (offset % texelSize != 0 || size % texelSize != 0) {
            throw new IllegalArgumentException("Buffer clear range must be texel aligned");
        }
        boolean fillByte = value == null || texelSize == 1;
        int flags = GL30C.GL_MAP_WRITE_BIT | (fillByte ? GL30C.GL_MAP_INVALIDATE_RANGE_BIT : GL30C.GL_MAP_READ_BIT);
        long destination = mapRange(target, offset, size, flags);
        try {
            if (fillByte) {
                MemoryUtil.memSet(destination, value == null ? 0 : value.get(value.position()), size);
                return;
            }
            MemoryUtil.memCopy(MemoryUtil.memAddress(value), destination, texelSize);
            for (long filled = texelSize; filled < size; filled *= 2) {
                MemoryUtil.memCopy(destination, destination + filled, Math.min(filled, size - filled));
            }
        } finally {
            Reference.reachabilityFence(value);
            unmap(target);
        }
    }

    private static long mapRange(int target, long offset, long length, int flags) {
        if (offset < 0 || length < 0 || length > size(target) - offset) {
            throw new IllegalArgumentException("Invalid buffer range at " + offset + " of length " + length);
        }
        long address = GL30C.nglMapBufferRange(target, offset, length, flags);
        if (address == 0) throw new IllegalStateException("Could not map buffer target 0x" + Integer.toHexString(target));
        return address;
    }

    private static void unmap(int target) {
        if (!GL15C.glUnmapBuffer(target)) throw new IllegalStateException("Buffer contents invalidated during mapping");
    }
}
