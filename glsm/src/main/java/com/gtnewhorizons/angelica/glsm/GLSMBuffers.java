package com.gtnewhorizons.angelica.glsm;

import java.nio.Buffer;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import org.lwjgl.opengl.AMDPinnedMemory;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL46;

import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;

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
        switch (target) {
            case GL15.GL_ARRAY_BUFFER, GL15.GL_ELEMENT_ARRAY_BUFFER, GL21.GL_PIXEL_PACK_BUFFER, GL21.GL_PIXEL_UNPACK_BUFFER,
                GL30.GL_TRANSFORM_FEEDBACK_BUFFER, GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, GL31.GL_TEXTURE_BUFFER,
                GL31.GL_UNIFORM_BUFFER, GL40.GL_DRAW_INDIRECT_BUFFER, GL42.GL_ATOMIC_COUNTER_BUFFER, GL43.GL_DISPATCH_INDIRECT_BUFFER,
                GL43.GL_SHADER_STORAGE_BUFFER, GL44.GL_QUERY_BUFFER, GL46.GL_PARAMETER_BUFFER, AMDPinnedMemory.GL_EXTERNAL_VIRTUAL_MEMORY_BUFFER_AMD
                -> bindBufferInternal(ctx(), target, buffer);
            default -> GLStateManager.recordError(GL11.GL_INVALID_ENUM);
        }
    }

    static void bindBufferInternal(GLContextState glCtx, int target, int buffer) {
        RENDER_BACKEND.bindBuffer(target, buffer);
        trackBufferBinding(glCtx, target, buffer);
    }

    private static void trackBufferBinding(GLContextState glCtx, int target, int buffer) {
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
        } else if (buffer == 0) {
            glCtx.boundOtherBuffers.remove(target);
        } else {
            glCtx.boundOtherBuffers.put(target, buffer);
        }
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
        onIndexStore(target, 0, size);
        CaptureResources.bufferData(target, size, usage);
    }

    public static void glBufferData(int target, int[] data, int usage) {
        if (ProvokingVertexEmulation.ENABLED) {
            final ByteBuffer copy = copyOf(data);
            try { glBufferData(target, copy, usage); } finally { MemoryUtilities.memFree(copy); }
            return;
        }
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        CaptureResources.bufferData(target, (long) data.length * Integer.BYTES, usage);
    }

    public static void glBufferData(int target, float[] data, int usage) {
        if (ProvokingVertexEmulation.ENABLED) {
            final ByteBuffer copy = copyOf(data);
            try { glBufferData(target, copy, usage); } finally { MemoryUtilities.memFree(copy); }
            return;
        }
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        CaptureResources.bufferData(target, (long) data.length * Float.BYTES, usage);
    }

    public static void glBufferData(int target, ByteBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        if (ProvokingVertexEmulation.ENABLED) onIndexStore(target, MemoryUtilities.memAddress(data), data.remaining());
        CaptureResources.bufferData(target, data.remaining(), usage);
    }

    public static void glBufferData(int target, ShortBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        if (ProvokingVertexEmulation.ENABLED) onIndexStore(target, MemoryUtilities.memAddress(data), (long) data.remaining() * Short.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Short.BYTES, usage);
    }

    public static void glBufferData(int target, IntBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        if (ProvokingVertexEmulation.ENABLED) onIndexStore(target, MemoryUtilities.memAddress(data), (long) data.remaining() * Integer.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Integer.BYTES, usage);
    }

    public static void glBufferData(int target, FloatBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        if (ProvokingVertexEmulation.ENABLED) onIndexStore(target, MemoryUtilities.memAddress(data), (long) data.remaining() * Float.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Float.BYTES, usage);
    }

    public static void glBufferData(int target, DoubleBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        if (ProvokingVertexEmulation.ENABLED) onIndexStore(target, MemoryUtilities.memAddress(data), (long) data.remaining() * Double.BYTES);
        CaptureResources.bufferData(target, (long) data.remaining() * Double.BYTES, usage);
    }

    public static void glBufferData(int target, LongBuffer data, int usage) { onBufferRespec(target); glBufferData(target, MemoryUtilities.memByteBuffer(data), usage); }

    public static void glBufferData(int target, short[] data, int usage) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferData(target, copy, usage);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferData(int target, long[] data, int usage) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferData(target, copy, usage);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferData(int target, double[] data, int usage) {
        final ByteBuffer copy = GLStateManager.copyOf(data);
        GLSMBuffers.glBufferData(target, copy, usage);
        MemoryUtilities.memFree(copy);
    }

    public static void glBufferSubData(int target, long offset, ByteBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        if (ProvokingVertexEmulation.ENABLED) {
            ProvokingVertexEmulation.onWrite(bufferForTarget(ctx(), target), offset, MemoryUtilities.memAddress(data), data.remaining());
        }
    }

    public static void glBufferSubData(int target, long offset, ShortBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); onIndexWrite(target); }

    public static void glBufferSubData(int target, long offset, IntBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); onIndexWrite(target); }

    public static void glBufferSubData(int target, long offset, FloatBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); onIndexWrite(target); }

    public static void glBufferSubData(int target, long offset, DoubleBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); onIndexWrite(target); }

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

    public static void glGetBufferSubData(int target, long offset, java.nio.ByteBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, java.nio.ShortBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, java.nio.IntBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, java.nio.FloatBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

    public static void glGetBufferSubData(int target, long offset, java.nio.DoubleBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); }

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

    public static int glGetBufferParameteri(int target, int pname) { rejectExitCapture(); return RENDER_BACKEND.getBufferParameteri(target, pname); }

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

    private static int bufferForTarget(GLContextState glCtx, int target) {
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

    private static void onIndexStore(int target, long source, long size) {
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onRespecify(bufferForTarget(ctx(), target), target, source, size);
    }

    private static void onIndexWrite(int target) {
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onWrite(bufferForTarget(ctx(), target));
    }

    private static void onNamedBufferRespec(int buffer) {
        rejectExitCapture();
        if (!FfpExtendedAttribs.isEmpty()) {
            FfpExtendedAttribs.onBufferRespecified(ctx(), buffer);
        }
    }

    /** A map that can write changes the contents without a respecification call, so derived data goes stale. */
    private static void onBufferMap(int target, int access) {
        if (access == GL15.GL_READ_ONLY) return;
        onBufferWriteMap(target);
    }

    private static void onBufferMapRange(int target, int access) {
        if ((access & GL30.GL_MAP_WRITE_BIT) == 0) return;
        if ((access & GL44.GL_MAP_PERSISTENT_BIT) != 0) {
            markPersistentlyMapped(target);
            return;
        }
        onBufferWriteMap(target);
    }

    private static void onBufferWriteMap(int target) {
        final GLContextState glCtx = ctx();
        final int buffer = bufferForTarget(glCtx, target);
        if (buffer == 0) return;
        glCtx.writeMappedBuffers.add(buffer);
        if (!FfpExtendedAttribs.isEmpty()) FfpExtendedAttribs.onBufferRespecified(glCtx, buffer);
    }

    private static void onBufferUnmap(int target) {
        final GLContextState glCtx = ctx();
        final int buffer = bufferForTarget(glCtx, target);
        if (buffer == 0) return;
        if (glCtx.writeMappedBuffers.remove(buffer) && !FfpExtendedAttribs.isEmpty()) {
            FfpExtendedAttribs.onBufferRespecified(glCtx, buffer);
        }
    }

    /** Immutable storage handed to a persistent map is rewritten without any further buffer call. */
    private static void markPersistentlyMapped(int target) {
        final GLContextState glCtx = ctx();
        final int buffer = bufferForTarget(glCtx, target);
        if (buffer != 0) FfpExtendedAttribs.markPersistent(glCtx, buffer);
    }

    private static void onBufferStorage(int target, int flags) {
        rejectExitCapture();
        if ((flags & GL44.GL_MAP_PERSISTENT_BIT) != 0) {
            if (!RENDER_BACKEND.isBufferImmutable(bufferForTarget(ctx(), target))) markPersistentlyMapped(target);
            return;
        }
        onBufferRespec(target);
    }

    static int checkedSize(long size) {            if (size < 0 || size > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Buffer range does not fit a ByteBuffer wrapper: " + size);
            }
            return (int) size;
        }

    public static ByteBuffer glMapBuffer(int target, int access) {
        rejectExitCapture();
        onBufferMap(target, access);
        final ByteBuffer mapped = RENDER_BACKEND.mapBuffer(target, access);
        trackLegacyMap(target, access, mapped);
        return mapped;
    }

    public static ByteBuffer glMapBuffer(int target, int access, ByteBuffer old_buffer) { return glMapBuffer(target, access); }

    public static ByteBuffer glMapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        rejectExitCapture();
        onBufferMap(target, access);
        final ByteBuffer mapped = RENDER_BACKEND.mapBuffer(target, access, length, old_buffer);
        trackLegacyMap(target, access, mapped);
        return mapped;
    }

    private static void trackLegacyMap(int target, int access, ByteBuffer mapped) {
        if (!ProvokingVertexEmulation.ENABLED || mapped == null || access == GL15.GL_READ_ONLY) return;
        ProvokingVertexEmulation.onWriteMap(bufferForTarget(ctx(), target), MemoryUtilities.memAddress(mapped), 0,
            mapped.remaining(), GL30.GL_MAP_WRITE_BIT);
    }

    public static ByteBuffer glMapBufferRange(int target, long offset, long length, int access) {
        rejectExitCapture();
        onBufferMapRange(target, access);
        final ByteBuffer mapped = RENDER_BACKEND.mapBufferRange(target, offset, length, access);
        if (ProvokingVertexEmulation.ENABLED && mapped != null) trackMapRange(target, offset, length, access, MemoryUtilities.memAddress(mapped));
        return mapped;
    }

    public static ByteBuffer glMapBufferRange(int target, long offset, long length, int access, ByteBuffer old_buffer) { return glMapBufferRange(target, offset, length, access); }

    public static long glMapBufferRangeAddress(int target, long offset, long length, int access) {
        rejectExitCapture();
        onBufferMapRange(target, access);
        final long address = RENDER_BACKEND.mapBufferRangeAddress(target, offset, length, access);
        if (ProvokingVertexEmulation.ENABLED && address != 0L) trackMapRange(target, offset, length, access, address);
        return address;
    }

    private static void trackMapRange(int target, long offset, long length, int access, long address) {
        if ((access & GL30.GL_MAP_WRITE_BIT) == 0) return;
        final int buffer = bufferForTarget(ctx(), target);
        if ((access & GL44.GL_MAP_PERSISTENT_BIT) != 0) ProvokingVertexEmulation.onGpuWritable(buffer);
        else ProvokingVertexEmulation.onWriteMap(buffer, address, offset, length, access);
    }

    public static void glFlushMappedBufferRange(int target, long offset, long length) {
        rejectExitCapture();
        RENDER_BACKEND.flushMappedBufferRange(target, offset, length);
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onFlush(bufferForTarget(ctx(), target), offset, length);
    }

    public static boolean glUnmapBuffer(int target) {
        rejectExitCapture();
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onUnmap(bufferForTarget(ctx(), target));
        onBufferUnmap(target);
        return RENDER_BACKEND.unmapBuffer(target);
    }

    public static int glGetBufferParameter(int target, int pname) { return glGetBufferParameteri(target, pname); }

    public static void glGetBufferParameter(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParameteri(target, pname)); }

    public static void glGetBufferParameteriv(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParameteri(target, pname)); }

    public static void glGetBufferParameteriv(int target, int pname, int[] params) { params[0] = glGetBufferParameteri(target, pname); }

    public static void glBufferStorage(int target, ByteBuffer data, int flags) {
        onBufferStorage(target, flags);
        RENDER_BACKEND.bufferStorage(target, data, flags);
        if (ProvokingVertexEmulation.ENABLED) onIndexStore(target, MemoryUtilities.memAddress(data), data.remaining());
        CaptureResources.bufferStorage(target, data.remaining(), flags);
    }

    public static void glBufferStorage(int target, long size, int flags) {
        onBufferStorage(target, flags);
        RENDER_BACKEND.bufferStorage(target, size, flags);
        onIndexStore(target, 0, size);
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
        ProvokingVertexEmulation.onRespecify(buffer, 0, 0, size);
        CaptureResources.namedBufferData(buffer, size, usage);
    }

    public static void glNamedBufferData(int buffer, ByteBuffer data, int usage) {
        onNamedBufferRespec(buffer);
        RENDER_BACKEND.namedBufferData(buffer, data, usage);
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onRespecify(buffer, 0, MemoryUtilities.memAddress(data), data.remaining());
        CaptureResources.namedBufferData(buffer, data.remaining(), usage);
    }

    public static void glNamedBufferData(int buffer, FloatBuffer data, int usage) {
        onNamedBufferRespec(buffer);
        RENDER_BACKEND.namedBufferData(buffer, data, usage);
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onRespecify(buffer, 0, MemoryUtilities.memAddress(data), (long) data.remaining() * Float.BYTES);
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
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onWrite(buffer, offset, MemoryUtilities.memAddress(data), data.remaining());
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

    /** Each context has independent binding points and can migrate to a device with different limits. */
    static final class IndexedBindings {
        final int[] names = new int[GLStateManager.INDEXED_BUFFER_SLOTS];
        final long[] offsets = new long[names.length];
        final long[] sizes = new long[names.length];
        private IndexedLimits limits;

        void reset() {
            limits = null;
            Arrays.fill(names, 0);
            Arrays.fill(offsets, 0);
            Arrays.fill(sizes, 0);
        }

        void delete(int buffer) {
            for (int i = 0; i < names.length; i++) {
                if (names[i] == buffer) set(i, 0, 0, 0);
            }
        }

        void set(int index, int buffer, long offset, long size) {
            if (index >= names.length) return;
            names[index] = buffer;
            offsets[index] = offset;
            sizes[index] = size;
        }
    }

    private record IndexedLimits(int count, int offsetAlignment, int sizeAlignment) {}

    private static IndexedLimits loadIndexedLimits(int target) {
        if (!RenderSystem.supportsIndexedBufferTarget(target)) {
            return new IndexedLimits(0, 1, 1);
        }
        return switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> new IndexedLimits(RENDER_BACKEND.getInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS),
                RENDER_BACKEND.getInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT), 1);
            case GL43.GL_SHADER_STORAGE_BUFFER -> new IndexedLimits(RENDER_BACKEND.getShaderStorageBindingLimit(),
                RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT), 1);
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> new IndexedLimits(RENDER_BACKEND.getInteger(GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS),
                Integer.BYTES, 1);
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER -> new IndexedLimits(RENDER_BACKEND.getInteger(GL30.GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS),
                Integer.BYTES, Integer.BYTES);
            default -> throw new IllegalArgumentException("Unknown indexed buffer target: " + target);
        };
    }

    private static IndexedBindings bindings(GLContextState context, int target) {
        return switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> context.uniformBuffers;
            case GL43.GL_SHADER_STORAGE_BUFFER -> context.storageBuffers;
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> context.atomicCounterBuffers;
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER -> context.feedbackBuffers;
            default -> null;
        };
    }

    static IndexedBindings checkIndexedBinding(int target, int index) {
        final IndexedBindings slots = bindings(ctx(), target);
        if (slots == null) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return null;
        }
        if (slots.limits == null) slots.limits = loadIndexedLimits(target);
        if (index < 0 || index >= slots.limits.count) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return null;
        }
        return slots;
    }

    public static void glBindBufferBase(int target, int index, int buffer) {
        rejectExitCapture();
        final IndexedBindings slots = checkIndexedBinding(target, index);
        if (slots == null) return;
        RENDER_BACKEND.bindBufferBase(target, index, buffer);
        trackBufferBinding(ctx(), target, buffer);
        slots.set(index, buffer, 0, 0);
        ProvokingVertexEmulation.onIndexedBind(target, buffer);
    }

    public static void glBindBufferRange(int target, int index, int buffer, long offset, long size) {
        if (buffer == 0) {
            glBindBufferBase(target, index, 0);
            return;
        }
        rejectExitCapture();
        final IndexedBindings slots = checkIndexedBinding(target, index);
        if (slots == null) return;
        if (size <= 0 || offset < 0 || offset % slots.limits.offsetAlignment != 0 || size % slots.limits.sizeAlignment != 0) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        RENDER_BACKEND.bindBufferRange(target, index, buffer, offset, size);
        trackBufferBinding(ctx(), target, buffer);
        slots.set(index, buffer, offset, size);
        ProvokingVertexEmulation.onIndexedBind(target, buffer);
    }

    public static int getIndexedBufferBinding(int target, int index) {
        final IndexedBindings slots = checkIndexedBinding(target, index);
        if (slots == null) return 0;
        if (!shouldBypassCache() && index < slots.names.length) return slots.names[index];
        return RENDER_BACKEND.getIndexedBufferBinding(target, index);
    }

    static int indexedBufferTarget(int pname) {
        return switch (pname) {
            case GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_UNIFORM_BUFFER_START, GL31.GL_UNIFORM_BUFFER_SIZE -> GL31.GL_UNIFORM_BUFFER;
            case GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_SHADER_STORAGE_BUFFER_START, GL43.GL_SHADER_STORAGE_BUFFER_SIZE -> GL43.GL_SHADER_STORAGE_BUFFER;
            case GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING, GL42.GL_ATOMIC_COUNTER_BUFFER_START, GL42.GL_ATOMIC_COUNTER_BUFFER_SIZE -> GL42.GL_ATOMIC_COUNTER_BUFFER;
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_START, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_SIZE -> GL30.GL_TRANSFORM_FEEDBACK_BUFFER;
            default -> 0;
        };
    }

    static long indexedBufferValue(int pname, int index) {
        final IndexedBindings slots = bindings(ctx(), indexedBufferTarget(pname));
        return switch (pname) {
            case GL31.GL_UNIFORM_BUFFER_START, GL43.GL_SHADER_STORAGE_BUFFER_START,
                 GL42.GL_ATOMIC_COUNTER_BUFFER_START, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_START -> slots.offsets[index];
            case GL31.GL_UNIFORM_BUFFER_SIZE, GL43.GL_SHADER_STORAGE_BUFFER_SIZE,
                 GL42.GL_ATOMIC_COUNTER_BUFFER_SIZE, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_SIZE -> slots.sizes[index];
            default -> slots.names[index];
        };
    }

    public static void glClearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.clearBufferData(target, internalformat, format, type, data);
        onIndexWrite(target);
    }

    public static void glClearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.clearBufferSubData(target, internalFormat, offset, size, format, type, data);
        onIndexWrite(target);
    }

    public static void glCopyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        onBufferRespec(writeTarget);
        RENDER_BACKEND.copyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
        if (ProvokingVertexEmulation.ENABLED) {
            final GLContextState glCtx = ctx();
            ProvokingVertexEmulation.onCopy(glCtx, bufferForTarget(glCtx, readTarget), readOffset, bufferForTarget(glCtx, writeTarget), writeOffset, size);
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
