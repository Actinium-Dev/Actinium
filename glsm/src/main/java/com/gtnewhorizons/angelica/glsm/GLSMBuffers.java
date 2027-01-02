package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.copyOf;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.invalidateDeletedBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.shouldBypassCache;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMBuffers {

    private GLSMBuffers() {}

    public static void glDeleteBuffers(int buffer) {
        rejectExitCapture();
        if (buffer == 0) return;
        BufferContents.onDelete(buffer);
        ProvokingVertexEmulation.onDelete(buffer);
        FfpExtendedAttribs.onDeleteBuffer(ctx(), buffer);
        invalidateDeletedBuffer(buffer);
        RENDER_BACKEND.deleteBuffers(buffer);
        CaptureResources.deleted("buffer", buffer);
    }

    public static void glDeleteBuffers(IntBuffer buffers) {
        rejectExitCapture();
        for (int i = buffers.position(); i < buffers.limit(); i++) {
            final int buffer = buffers.get(i);
            if (buffer == 0) continue;
            BufferContents.onDelete(buffer);
            ProvokingVertexEmulation.onDelete(buffer);
            FfpExtendedAttribs.onDeleteBuffer(ctx(), buffer);
            invalidateDeletedBuffer(buffer);
        }
        RENDER_BACKEND.deleteBuffers(buffers);
        if (RenderCaptures.isActive()) {
            for (int i = buffers.position(); i < buffers.limit(); i++) CaptureResources.deleted("buffer", buffers.get(i));
        }
    }

    public static void glDeleteBuffers(int[] buffers) {
        for (int buffer : buffers) {
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    public static void glBindBuffer(int target, int buffer) {
        rejectExitCapture();
        bindBufferInternal(ctx(), target, buffer);
    }

    static void bindBufferInternal(GLContextState glCtx, int target, int buffer) {
        RENDER_BACKEND.bindBuffer(target, buffer);
        if ((target == GL31.GL_UNIFORM_BUFFER || target == GL43.GL_SHADER_STORAGE_BUFFER)
            && !validShaderBuffer(glCtx, buffer)) return;
        if (target == GL15.GL_ARRAY_BUFFER) {
            glCtx.boundVBO = buffer;
        } else if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) {
            glCtx.vaos.onBindEBO(buffer);
        } else if (target == GL21.GL_PIXEL_UNPACK_BUFFER) {
            glCtx.boundPixelUnpackBuffer = buffer;
        } else if (target == GL21.GL_PIXEL_PACK_BUFFER) {
            glCtx.boundPixelPackBuffer = buffer;
        } else if (target == GL31.GL_COPY_READ_BUFFER) {
            glCtx.boundCopyReadBuffer = buffer;
        } else if (target == GL31.GL_COPY_WRITE_BUFFER) {
            glCtx.boundCopyWriteBuffer = buffer;
        } else if (target == GL43.GL_SHADER_STORAGE_BUFFER) {
            glCtx.boundStorageBuffer = buffer;
        } else {
            trackOtherBuffer(glCtx, target, buffer);
        }
    }

    // glGenBuffers reserves a name, but glIsBuffer can only verify it after the first bind.
    private static boolean validShaderBuffer(GLContextState state, int buffer) {
        if (buffer == 0 || !RenderSystem.isCoreProfile() || !RENDER_BACKEND.isOpenGL()) return true;
        if (state.shaderBuffers.contains(buffer)) return true;
        if (!RENDER_BACKEND.isBuffer(buffer)) return false;
        state.shaderBuffers.add(buffer);
        return true;
    }

    private static void trackOtherBuffer(GLContextState glCtx, int target, int buffer) {
        if (buffer == 0) glCtx.boundOtherBuffers.remove(target);
        else glCtx.boundOtherBuffers.put(target, buffer);
    }

    public static int glGenBuffers() {
        return CaptureResources.created("buffer", RENDER_BACKEND.genBuffers());
    }

    public static void glGenBuffers(IntBuffer buffers) {
        for (int i = buffers.position(); i < buffers.limit(); i++) buffers.put(i, glGenBuffers());
    }

    public static void glGenBuffers(int[] buffers) {
        for (int i = 0; i < buffers.length; i++) buffers[i] = glGenBuffers();
    }

    public static void glBufferData(int target, long size, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, size, usage);
        respecified(target, usage, 0L, size);
        CaptureResources.bufferData(target, size, usage);
    }

    public static void glBufferData(int target, int[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }

    public static void glBufferData(int target, float[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }

    private static void glBufferDataCopied(int target, ByteBuffer data, int usage) {
        try {
            glBufferData(target, data, usage);
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    public static void glBufferData(int target, ByteBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        respecified(target, usage, address(data), data.remaining());
        CaptureResources.bufferData(target, data.remaining(), usage);
    }

    public static void glBufferData(int target, ShortBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        respecified(target, usage, address(data), (long) data.remaining() * Short.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Short.BYTES, usage);
    }

    public static void glBufferData(int target, IntBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        respecified(target, usage, address(data), (long) data.remaining() * Integer.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Integer.BYTES, usage);
    }

    public static void glBufferData(int target, FloatBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        respecified(target, usage, address(data), (long) data.remaining() * Float.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Float.BYTES, usage);
    }

    public static void glBufferData(int target, DoubleBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        respecified(target, usage, address(data), (long) data.remaining() * Double.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Double.BYTES, usage);
    }

    public static void glBufferData(int target, LongBuffer data, int usage) { glBufferData(target, MemoryUtilities.memByteBuffer(data), usage); }

    public static void glBufferData(int target, short[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }

    public static void glBufferData(int target, long[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }

    public static void glBufferData(int target, double[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }

    public static void glBufferSubData(int target, long offset, ByteBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        wroteNamed(bufferForTarget(ctx(), target), offset, data, data.remaining());
    }

    public static void glBufferSubData(int target, long offset, ShortBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        wroteNamed(bufferForTarget(ctx(), target), offset, data, (long) data.remaining() * Short.BYTES);
    }

    public static void glBufferSubData(int target, long offset, IntBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        wroteNamed(bufferForTarget(ctx(), target), offset, data, (long) data.remaining() * Integer.BYTES);
    }

    public static void glBufferSubData(int target, long offset, FloatBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        wroteNamed(bufferForTarget(ctx(), target), offset, data, (long) data.remaining() * Float.BYTES);
    }

    public static void glBufferSubData(int target, long offset, DoubleBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        wroteNamed(bufferForTarget(ctx(), target), offset, data, (long) data.remaining() * Double.BYTES);
    }

    public static void glBufferSubData(int target, long offset, LongBuffer data) { glBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glBufferSubData(int target, long offset, short[] data) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferSubData(target, offset, copy);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferSubData(int target, long offset, int[] data) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferSubData(target, offset, copy);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferSubData(int target, long offset, long[] data) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferSubData(target, offset, copy);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferSubData(int target, long offset, float[] data) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferSubData(target, offset, copy);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferSubData(int target, long offset, double[] data) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferSubData(target, offset, copy);
        MemoryUtilities.memFree(copy);
    }

    public static void glGetBufferSubData(int target, long offset, ByteBuffer data) {
        rejectExitCapture();
        RENDER_BACKEND.getBufferSubData(target, offset, data);
    }

    public static void glGetBufferSubData(int target, long offset, ShortBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, IntBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, FloatBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, DoubleBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, LongBuffer data) { glGetBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glGetBufferSubData(int target, long offset, short[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 1);
        GLSMBuffers.glGetBufferSubData(target, offset, copy);
        copy.asShortBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }

    public static void glGetBufferSubData(int target, long offset, int[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 2);
        GLSMBuffers.glGetBufferSubData(target, offset, copy);
        copy.asIntBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }

    public static void glGetBufferSubData(int target, long offset, long[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 3);
        GLSMBuffers.glGetBufferSubData(target, offset, copy);
        copy.asLongBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }

    public static void glGetBufferSubData(int target, long offset, float[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 2);
        GLSMBuffers.glGetBufferSubData(target, offset, copy);
        copy.asFloatBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }

    public static void glGetBufferSubData(int target, long offset, double[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 3);
        GLSMBuffers.glGetBufferSubData(target, offset, copy);
        copy.asDoubleBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }

    public static int glGetBufferParameteri(int target, int pname) {
        rejectExitCapture();
        if (pname == GL15.GL_BUFFER_SIZE) {
            final long size = BufferContents.size(bufferForTarget(ctx(), target));
            if (size >= 0L) return (int) Math.min(size, Integer.MAX_VALUE);
        }
        return RENDER_BACKEND.getBufferParameteri(target, pname);
    }

    public static void glDeleteSync(long sync) {
        rejectExitCapture();
        RENDER_BACKEND.deleteSync(sync);
    }

    public static long glFenceSync(int condition, int flags) { rejectExitCapture(); return RENDER_BACKEND.fenceSync(condition, flags); }

    public static int glClientWaitSync(long sync, int flags, long timeout) { rejectExitCapture(); return RENDER_BACKEND.clientWaitSync(sync, flags, timeout); }

    public static void glWaitSync(long sync, int flags, long timeout) { rejectExitCapture(); RENDER_BACKEND.waitSync(sync, flags, timeout); }

    public static int glGetSynci(long sync, int pname, IntBuffer length) { rejectExitCapture(); return RENDER_BACKEND.getSynci(sync, pname, length); }

    public static int glCreateBuffers() {
            return CaptureResources.created("buffer", RENDER_BACKEND.createBuffers());
        }

    public static void glCreateBuffers(IntBuffer buffers) {
            for (int i = buffers.position(); i < buffers.limit(); i++) buffers.put(i, CaptureResources.created("buffer", RENDER_BACKEND.createBuffers()));
        }

    public static void glCreateBuffers(int[] buffers) {
            for (int i = 0; i < buffers.length; i++) buffers[i] = CaptureResources.created("buffer", RENDER_BACKEND.createBuffers());
        }

    public static void nglBufferData(int target, long size, long data, int usage) {
            if (data == 0L) {
                glBufferData(target, size, usage);
                return;
            }
            glBufferData(target, MemoryUtilities.memByteBuffer(data, checkedSize(size)), usage);
        }

    static int bufferForTarget(GLContextState glCtx, int target) {
        if (target == GL15.GL_ARRAY_BUFFER) return glCtx.boundVBO;
        if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) return glCtx.vaos.boundEBO;
        if (target == GL31.GL_COPY_READ_BUFFER) return glCtx.boundCopyReadBuffer;
        if (target == GL31.GL_COPY_WRITE_BUFFER) return glCtx.boundCopyWriteBuffer;
        if (target == GL21.GL_PIXEL_UNPACK_BUFFER) return glCtx.boundPixelUnpackBuffer;
        if (target == GL21.GL_PIXEL_PACK_BUFFER) return glCtx.boundPixelPackBuffer;
        if (target == GL43.GL_SHADER_STORAGE_BUFFER) return glCtx.boundStorageBuffer;
        return glCtx.boundOtherBuffers.get(target);
    }

    private static void onBufferRespec(int target) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final int buffer = bufferForTarget(glCtx, target);
        if (buffer != 0) onNamedBufferRespec(buffer);
    }

    private static long address(Buffer data) {
        return data.isDirect() ? MemoryUtilities.memAddress(data) : 0L;
    }

    static void wrote(int target) {
        final int buffer = bufferForTarget(ctx(), target);
        if (buffer == 0) return;
        BufferContents.forget(buffer);
        onNamedBufferRespec(buffer);
        ProvokingVertexEmulation.onWrite(buffer);
    }

    static void gpuWritable(int buffer) {
        if (buffer == 0) return;
        BufferContents.onGpuWritable(buffer);
        onNamedBufferRespec(buffer);
        ProvokingVertexEmulation.onGpuWritable(buffer);
    }

    private static void wroteNamed(int buffer, long offset, Buffer data, long size) {
        if (!data.isDirect()) {
            BufferContents.forget(buffer);
            ProvokingVertexEmulation.onWrite(buffer);
            return;
        }
        final long src = MemoryUtilities.memAddress(data);
        BufferContents.write(buffer, offset, src, size);
        ProvokingVertexEmulation.onWrite(buffer, offset, src, size);
    }

    private static void respecified(int target, int usage, long src, long size) {
        respecified(bufferForTarget(ctx(), target), target, usage, src, size);
    }

    private static void respecified(int buffer, int target, int usage, long src, long size) {
        final boolean copy = usage == GL15.GL_STATIC_DRAW || usage == GL15.GL_DYNAMIC_DRAW;
        BufferContents.specify(buffer, isUsage(usage) ? size : -1L, false, copy ? vertexSource(target, src) : 0L, true);
        ProvokingVertexEmulation.onRespecify(buffer, target, src, size);
    }

    private static void storageSpecified(int target, int flags, long src, long size) {
        final int buffer = bufferForTarget(ctx(), target);
        final boolean legal = size > 0 && isStorageFlags(flags);
        final boolean persistent = (flags & GL44.GL_MAP_PERSISTENT_BIT) != 0;
        // GLES implements buffer storage with a mutable glBufferData allocation.
        final boolean immutable = !RenderSystem.isGLES();
        BufferContents.specify(buffer, legal ? size : -1L, immutable, persistent ? 0L : vertexSource(target, src),
            !immutable || (flags & GL44.GL_DYNAMIC_STORAGE_BIT) != 0);
        ProvokingVertexEmulation.onRespecify(buffer, target, src, size);
    }

    private static long vertexSource(int target, long src) {
        final boolean vertices = target == GL15.GL_ARRAY_BUFFER || target == GL15.GL_ELEMENT_ARRAY_BUFFER || target == 0;
        return vertices && ctx().internalGlDepth == 0 ? src : 0L;
    }

    private static boolean isUsage(int usage) {
        final int index = usage - GL15.GL_STREAM_DRAW;
        return index >= 0 && index <= GL15.GL_DYNAMIC_COPY - GL15.GL_STREAM_DRAW && (index & 3) != 3;
    }

    private static boolean isStorageFlags(int flags) {
        final int access = GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT;
        if ((flags & ~(access | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL44.GL_DYNAMIC_STORAGE_BIT | GL44.GL_CLIENT_STORAGE_BIT)) != 0) return false;
        if ((flags & GL44.GL_MAP_PERSISTENT_BIT) == 0) return (flags & GL44.GL_MAP_COHERENT_BIT) == 0;
        return (flags & access) != 0;
    }

    private static void onNamedBufferRespec(int buffer) {
        rejectExitCapture();
        if (!FfpExtendedAttribs.isEmpty()) {
            FfpExtendedAttribs.onBufferRespecified(ctx(), buffer);
        }
    }

    private static void onBufferStorage(int target, int flags) {
        onBufferRespec(target);
        if ((flags & GL44.GL_MAP_PERSISTENT_BIT) == 0) return;
        final int buffer = bufferForTarget(ctx(), target);
        if (!RENDER_BACKEND.isBufferImmutable(buffer)) gpuWritable(buffer);
    }

    static int checkedSize(long size) {            if (size < 0 || size > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Buffer range does not fit a ByteBuffer wrapper: " + size);
            }
            return (int) size;
        }

    public static ByteBuffer glMapBuffer(int target, int access) {
        rejectExitCapture();
        final ByteBuffer mapped = RENDER_BACKEND.mapBuffer(target, access);
        trackLegacyMap(target, access, mapped);
        return mapped;
    }

    public static ByteBuffer glMapBuffer(int target, int access, ByteBuffer old_buffer) { return glMapBuffer(target, access); }

    public static ByteBuffer glMapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        rejectExitCapture();
        final ByteBuffer mapped = RENDER_BACKEND.mapBuffer(target, access, length, old_buffer);
        trackLegacyMap(target, access, mapped);
        return mapped;
    }

    private static void trackLegacyMap(int target, int access, ByteBuffer mapped) {
        if (mapped == null || access == GL15.GL_READ_ONLY) return;
        trackMapRange(target, 0L, mapped.remaining(), GL30.GL_MAP_WRITE_BIT, MemoryUtilities.memAddress(mapped));
    }

    public static ByteBuffer glMapBufferRange(int target, long offset, long length, int access) {
        rejectExitCapture();
        final ByteBuffer mapped = RENDER_BACKEND.mapBufferRange(target, offset, length, access);
        if (mapped != null) trackMapRange(target, offset, length, access, MemoryUtilities.memAddress(mapped));
        return mapped;
    }

    public static ByteBuffer glMapBufferRange(int target, long offset, long length, int access, ByteBuffer old_buffer) { return glMapBufferRange(target, offset, length, access); }

    public static long glMapBufferRangeAddress(int target, long offset, long length, int access) {
        rejectExitCapture();
        final long address = RENDER_BACKEND.mapBufferRangeAddress(target, offset, length, access);
        if (address != 0L) trackMapRange(target, offset, length, access, address);
        return address;
    }

    private static void trackMapRange(int target, long offset, long length, int access, long address) {
        if ((access & GL30.GL_MAP_WRITE_BIT) == 0) return;
        final int buffer = bufferForTarget(ctx(), target);
        if ((access & GL44.GL_MAP_PERSISTENT_BIT) != 0) {
            gpuWritable(buffer);
            return;
        }
        BufferContents.forget(buffer);
        onNamedBufferRespec(buffer);
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onWriteMap(buffer, address, offset, length, access);
    }

    public static void glFlushMappedBufferRange(int target, long offset, long length) {
        rejectExitCapture();
        RENDER_BACKEND.flushMappedBufferRange(target, offset, length);
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onFlush(bufferForTarget(ctx(), target), offset, length);
    }

    public static boolean glUnmapBuffer(int target) {
        rejectExitCapture();
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onUnmap(bufferForTarget(ctx(), target));
        return RENDER_BACKEND.unmapBuffer(target);
    }

    public static int glGetBufferParameter(int target, int pname) { return glGetBufferParameteri(target, pname); }

    public static void glGetBufferParameter(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParameteri(target, pname)); }

    public static void glGetBufferParameteriv(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParameteri(target, pname)); }

    public static void glGetBufferParameteriv(int target, int pname, int[] params) { params[0] = glGetBufferParameteri(target, pname); }

    public static void glBufferStorage(int target, ByteBuffer data, int flags) {
        onBufferStorage(target, flags);
        RENDER_BACKEND.bufferStorage(target, data, flags);
        storageSpecified(target, flags, address(data), data.remaining());
        CaptureResources.bufferStorage(target, data.remaining(), flags);
    }

    public static void glBufferStorage(int target, long size, int flags) {
        onBufferStorage(target, flags);
        RENDER_BACKEND.bufferStorage(target, size, flags);
        storageSpecified(target, flags, 0L, size);
        CaptureResources.bufferStorage(target, size, flags);
    }

    public static void glBufferStorage(int target, ShortBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffer(data), flags); }

    public static void glBufferStorage(int target, IntBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffer(data), flags); }

    public static void glBufferStorage(int target, FloatBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffer(data), flags); }

    public static void glBufferStorage(int target, DoubleBuffer data, int flags) { glBufferStorage(target, MemoryUtilities.memByteBuffer(data), flags); }

    public static void glBufferStorage(int target, short[] data, int flags) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glBufferStorage(target, copy, flags);
            MemoryUtilities.memFree(copy);
        }

    public static void glBufferStorage(int target, int[] data, int flags) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glBufferStorage(target, copy, flags);
            MemoryUtilities.memFree(copy);
        }

    public static void glBufferStorage(int target, float[] data, int flags) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glBufferStorage(target, copy, flags);
            MemoryUtilities.memFree(copy);
        }

    public static void glBufferStorage(int target, double[] data, int flags) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glBufferStorage(target, copy, flags);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferData(int buffer, long size, int usage) {
        onNamedBufferRespec(buffer);
        RENDER_BACKEND.namedBufferData(buffer, size, usage);
        respecified(buffer, 0, usage, 0L, size);
        CaptureResources.namedBufferData(buffer, size, usage);
    }

    public static void glNamedBufferData(int buffer, ByteBuffer data, int usage) {
        onNamedBufferRespec(buffer);
        RENDER_BACKEND.namedBufferData(buffer, data, usage);
        respecified(buffer, 0, usage, address(data), data.remaining());
        CaptureResources.namedBufferData(buffer, data.remaining(), usage);
    }

    public static void glNamedBufferData(int buffer, FloatBuffer data, int usage) {
        onNamedBufferRespec(buffer);
        RENDER_BACKEND.namedBufferData(buffer, data, usage);
        respecified(buffer, 0, usage, address(data), (long) data.remaining() * Float.BYTES);
        CaptureResources.namedBufferData(buffer, (long) data.remaining() * Float.BYTES, usage);
    }

    public static void glNamedBufferData(int buffer, ShortBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteBuffer(data), usage); }

    public static void glNamedBufferData(int buffer, IntBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteBuffer(data), usage); }

    public static void glNamedBufferData(int buffer, LongBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteBuffer(data), usage); }

    public static void glNamedBufferData(int buffer, DoubleBuffer data, int usage) { glNamedBufferData(buffer, MemoryUtilities.memByteBuffer(data), usage); }

    public static void glNamedBufferData(int buffer, short[] data, int usage) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferData(buffer, copy, usage);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferData(int buffer, int[] data, int usage) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferData(buffer, copy, usage);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferData(int buffer, long[] data, int usage) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferData(buffer, copy, usage);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferData(int buffer, float[] data, int usage) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferData(buffer, copy, usage);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferData(int buffer, double[] data, int usage) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferData(buffer, copy, usage);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferSubData(int buffer, long offset, ByteBuffer data) {
        onNamedBufferRespec(buffer);
        RENDER_BACKEND.namedBufferSubData(buffer, offset, data);
        wroteNamed(buffer, offset, data, data.remaining());
    }

    public static void glNamedBufferSubData(int buffer, long offset, ShortBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glNamedBufferSubData(int buffer, long offset, IntBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glNamedBufferSubData(int buffer, long offset, LongBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glNamedBufferSubData(int buffer, long offset, FloatBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glNamedBufferSubData(int buffer, long offset, DoubleBuffer data) { glNamedBufferSubData(buffer, offset, MemoryUtilities.memByteBuffer(data)); }

    public static void glNamedBufferSubData(int buffer, long offset, short[] data) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferSubData(buffer, offset, copy);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferSubData(int buffer, long offset, int[] data) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferSubData(buffer, offset, copy);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferSubData(int buffer, long offset, long[] data) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferSubData(buffer, offset, copy);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferSubData(int buffer, long offset, float[] data) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferSubData(buffer, offset, copy);
            MemoryUtilities.memFree(copy);
        }

    public static void glNamedBufferSubData(int buffer, long offset, double[] data) {
            final ByteBuffer copy = GLStateManager.copyOf(data);
            glNamedBufferSubData(buffer, offset, copy);
            MemoryUtilities.memFree(copy);
        }

    public static void glBindBufferBase(int target, int index, int buffer) {
        rejectExitCapture();
        RENDER_BACKEND.bindBufferBase(target, index, buffer);
        trackIndexedBufferBinding(ctx(), target, index, buffer, 0, 0, false);
    }

    public static void glBindBufferRange(int target, int index, int buffer, long offset, long size) {
        rejectExitCapture();
        // Some drivers check alignment even though GL ignores the range on unbind.
        if (buffer == 0 && offset >= 0 && (target == GL31.GL_UNIFORM_BUFFER || target == GL43.GL_SHADER_STORAGE_BUFFER)) {
            offset = 0;
            size = 0;
        }
        RENDER_BACKEND.bindBufferRange(target, index, buffer, offset, size);
        trackIndexedBufferBinding(ctx(), target, index, buffer, offset, size, true);
    }

    private static int bindingLimit(GLContextState glCtx, int target) {
        if (target == GL31.GL_UNIFORM_BUFFER) {
            if (glCtx.uniformBufferLimit == 0)
                glCtx.uniformBufferLimit = RENDER_BACKEND.getInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS);
            return glCtx.uniformBufferLimit;
        }
        if (glCtx.storageBufferLimit == 0)
            glCtx.storageBufferLimit = RENDER_BACKEND.getShaderStorageBindingLimit();
        return glCtx.storageBufferLimit;
    }

    private static int offsetAlignment(GLContextState glCtx, int target) {
        if (target == GL31.GL_UNIFORM_BUFFER) {
            if (glCtx.uniformBufferAlignment == 0)
                glCtx.uniformBufferAlignment = RENDER_BACKEND.getInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT);
            return glCtx.uniformBufferAlignment;
        }
        if (glCtx.storageBufferAlignment == 0)
            glCtx.storageBufferAlignment = RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        return glCtx.storageBufferAlignment;
    }

    static boolean validIndexedBufferQuery(GLContextState glCtx, int target, int index) {
        if (index >= 0 && index < bindingLimit(glCtx, target)) return true;
        GLStateManager.recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static int[] indexedBufferBindings(GLContextState glCtx, int target, int index) {
        if (index < 0 || index >= GLStateManager.INDEXED_BUFFER_SLOTS) return null;
        if (target == GL31.GL_UNIFORM_BUFFER) return glCtx.uniformBufferBindings;
        if (target == GL43.GL_SHADER_STORAGE_BUFFER) return glCtx.storageBufferBindings;
        return null;
    }

    private static void trackIndexedBufferBinding(GLContextState glCtx, int target, int index, int buffer,
                                                  long offset, long size, boolean range) {
        if (target == GL31.GL_UNIFORM_BUFFER || target == GL43.GL_SHADER_STORAGE_BUFFER) {
            // Leave the backend error pending. Polling glGetError would consume unrelated errors.
            if (index < 0 || index >= bindingLimit(glCtx, target) || offset < 0) return;
            if (range && buffer != 0 && (size <= 0 || (offset != 0 && offset % offsetAlignment(glCtx, target) != 0))) return;
            if (!validShaderBuffer(glCtx, buffer)) return;
            final int[] bindings = indexedBufferBindings(glCtx, target, index);
            if (bindings != null) bindings[index] = buffer;
            if (target == GL43.GL_SHADER_STORAGE_BUFFER) {
                glCtx.boundStorageBuffer = buffer;
                if (bindings != null) {
                    glCtx.storageBufferOffsets[index] = offset;
                    glCtx.storageBufferSizes[index] = size;
                }
            } else {
                if (bindings != null) {
                    glCtx.uniformBufferOffsets[index] = offset;
                    glCtx.uniformBufferSizes[index] = size;
                }
                trackOtherBuffer(glCtx, target, buffer);
            }
            if (target == GL43.GL_SHADER_STORAGE_BUFFER) gpuWritable(buffer);
        } else if (target == GL30.GL_TRANSFORM_FEEDBACK_BUFFER || target == GL42.GL_ATOMIC_COUNTER_BUFFER) {
            // A rejected indexed bind leaves the previous generic binding intact.
            final int query = target == GL30.GL_TRANSFORM_FEEDBACK_BUFFER
                ? GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING : GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING;
            final int bound = RENDER_BACKEND.isOpenGL() ? RENDER_BACKEND.getInteger(query) : buffer;
            trackOtherBuffer(glCtx, target, bound);
            if (target == GL42.GL_ATOMIC_COUNTER_BUFFER && bound == buffer && index >= 0 && index < GLStateManager.INDEXED_BUFFER_SLOTS) {
                glCtx.atomicCounterBufferBindings[index] = buffer;
                glCtx.atomicCounterBufferOffsets[index] = offset;
                glCtx.atomicCounterBufferSizes[index] = size;
            }
            if (bound == buffer) gpuWritable(buffer);
        }
    }

    public static int getIndexedBufferBinding(int target, int index) {
        if (!shouldBypassCache()) {
            final GLContextState glCtx = ctx();
            final int[] bindings = indexedBufferBindings(glCtx, target, index);
            if (bindings != null && index < bindingLimit(glCtx, target)) return bindings[index];
        }
        return RENDER_BACKEND.getIndexedBufferBinding(target, index);
    }

    public static void glClearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        rejectExitCapture();
        RENDER_BACKEND.clearBufferData(target, internalformat, format, type, data);
        wrote(target);
    }

    public static void glClearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        rejectExitCapture();
        RENDER_BACKEND.clearBufferSubData(target, internalFormat, offset, size, format, type, data);
        wrote(target);
    }

    public static void glCopyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        onBufferRespec(writeTarget);
        RENDER_BACKEND.copyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
        final GLContextState glCtx = ctx();
        final int written = bufferForTarget(glCtx, writeTarget);
        BufferContents.forget(written);
        if (ProvokingVertexEmulation.ENABLED) {
            ProvokingVertexEmulation.onCopy(glCtx, bufferForTarget(glCtx, readTarget), readOffset, written, writeOffset, size);
        }
    }

    public static boolean glIsBuffer(int buffer) { rejectExitCapture(); return RENDER_BACKEND.isBuffer(buffer); }

    public static void glMemoryBarrier(int barriers) { rejectExitCapture(); RENDER_BACKEND.memoryBarrier(barriers); }

    public static void nglBufferSubData(int target, long offset, long size, long data) { glBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data, checkedSize(size))); }

    public static void nglGetBufferSubData(int target, long offset, long size, long data) { glGetBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data, checkedSize(size))); }

    public static long nglMapBuffer(int target, int access) {
        final ByteBuffer buf = glMapBuffer(target, access);
        return buf == null ? 0L : MemoryUtilities.memAddress0(buf);
    }

    public static int getBoundVBO() {
            return ctx().boundVBO;
        }

    public static int getBoundCopyReadBuffer() {
        return ctx().boundCopyReadBuffer;
    }

    public static int getBoundCopyWriteBuffer() {
        return ctx().boundCopyWriteBuffer;
    }
}
