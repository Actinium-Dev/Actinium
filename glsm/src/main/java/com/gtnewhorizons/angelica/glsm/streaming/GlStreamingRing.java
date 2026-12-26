package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Reclaims mapped input or GPU-written buffer ranges after their consuming commands complete. */
final class GlStreamingRing {

    private final int target;
    private final FenceSource fenceSource;
    private final int capacity;
    private final ByteBuffer mappedBuffer;
    private final long mappedAddress;
    private int bufferId;

    private static final long SYNC_WAIT_SLICE_NANOS = 10_000_000L;
    private static final long SYNC_WAIT_TOTAL_NANOS = 5_000_000_000L;
    private static long totalFencesIssued;

    private final FenceQueue fences = new FenceQueue();
    private int writePos;
    private int remaining;
    private int pendingBytes;
    private int wraps;
    private int fencesIssued;
    private int forcedReclaims;

    private GlStreamingRing(int target, int capacity, int bufferId, ByteBuffer mappedBuffer, FenceSource fenceSource) {
        this.target = target;
        this.fenceSource = fenceSource;
        this.capacity = capacity;
        this.bufferId = bufferId;
        this.mappedBuffer = mappedBuffer;
        this.mappedAddress = mappedBuffer == null ? 0L : memAddress0(mappedBuffer);
        this.remaining = capacity;
    }

    static GlStreamingRing create(int target, int capacity, boolean forceOrphan, FenceSource fenceSource) {
        if (forceOrphan || !RenderSystem.supportsBufferStorage()) return null;
        final int id = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(target, id);
        final int storageFlags = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_COHERENT_BIT | GL44.GL_CLIENT_STORAGE_BIT;
        RenderSystem.bufferStorage(target, capacity, storageFlags);
        final int mapFlags = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_COHERENT_BIT;
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(target, 0, capacity, mapFlags);
        GLSMBuffers.glBindBuffer(target, 0);
        if (mapped == null) {
            GLSMBuffers.glDeleteBuffers(id);
            GLStateManager.LOGGER.warn("Persistent map failed for streaming ring (target=0x{}, {} bytes)", Integer.toHexString(target), capacity);
            return null;
        }
        GLStateManager.LOGGER.info("Streaming ring created (target=0x{}, {}KB)", Integer.toHexString(target), capacity / 1024);
        return new GlStreamingRing(target, capacity, id, mapped, fenceSource);
    }

    /** Allocates GPU-only mutable storage without mapping it or changing the requested target's binding. */
    static GlStreamingRing createGpuOnly(int target, int capacity, FenceSource fenceSource) {
        final int previous = GLStateManager.shouldBypassCache() ? RENDER_BACKEND.getInteger(GL31.GL_COPY_WRITE_BUFFER)
            : GLSMBuffers.getBoundCopyWriteBuffer();
        final int id = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, id);
            GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, (long) capacity, GL15.GL_DYNAMIC_COPY);
        } catch (RuntimeException | Error failure) {
            GLSMBuffers.glDeleteBuffers(id);
            throw failure;
        } finally {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previous);
        }
        return new GlStreamingRing(target, capacity, id, null, fenceSource);
    }

    /** Returns the byte offset of a reserved range, or -1 when no range is available. */
    long reserve(int bytes, int alignment) {
        if (bytes <= capacity && pendingBytes >= capacity / 4 && !fence()) return -1;
        return reserve(bytes, alignment, true);
    }

    /** All earlier draws have been issued. Fence them only if this reservation needs their space. */
    long reserveAfterDraws(int bytes, int alignment) {
        return reserve(bytes, alignment, true);
    }

    /** Keeps each reserved range protected until a later frame fence. */
    long reserveUnfenced(int bytes, int alignment) {
        return reserve(bytes, alignment, false);
    }

    private long reserve(int bytes, int alignment, boolean fencePending) {
        if (bytes > capacity) return -1;
        if (remaining < capacity / 2) {
            reclaim();
        }
        final long aligned = (writePos + (long) alignment - 1) / alignment * alignment;
        final boolean wrap = aligned > capacity - bytes;
        final int offset = wrap ? 0 : (int) aligned;
        int waste = wrap ? capacity - writePos : offset - writePos;
        // A range larger than the old cursor can start at zero only after the entire ring is free.
        if (waste > capacity - bytes) {
            if (!ensureRemaining(capacity, fencePending)) return -1;
            waste = 0;
        } else if (!ensureRemaining(waste + bytes, fencePending)) {
            return -1;
        }
        if (wrap) wraps++;
        writePos = offset + bytes;
        remaining -= waste + bytes;
        pendingBytes += waste + bytes;
        return offset;
    }

    private boolean ensureRemaining(int needed, boolean fencePending) {
        if (!fencePending && needed > capacity - pendingBytes) return false;
        if (!fencePending && mappedBuffer == null && remaining < needed) {
            reclaim();
            return remaining >= needed;
        }
        while (remaining < needed) {
            if (fences.isEmpty()) {
                if (!fencePending || pendingBytes == 0 || !fence()) return false;
            }
            if (!syncOldest()) return false;
        }
        return true;
    }

    private boolean fence() {
        if (pendingBytes > 0) {
            final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
            final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.STREAM_FENCE_CREATE) : 0L;
            try {
                if (!fences.enqueue(GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0), pendingBytes)) {
                    GLStateManager.LOGGER.error("Streaming ring fence creation failed, retaining {} bytes", pendingBytes);
                    return false;
                }
            } finally {
                GLSMPerfDebug.end(GLSMPerfDebug.Stage.STREAM_FENCE_CREATE, perfStart);
            }
            pendingBytes = 0;
            fencesIssued++;
            totalFencesIssued++;
            if (perfDebugEnabled) {
                GLSMPerfDebug.recordFenceQueueDepth(fences.size());
            }
        }
        return true;
    }

    private void reclaim() {
        while (!fences.isEmpty()) {
            final long fenceId = fences.firstId();
            final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
            final long perfStart = perfDebugEnabled ? GLSMPerfDebug.now() : 0L;
            final int status = GLSMBuffers.glClientWaitSync(fenceId, 0, 0L);
            if (perfDebugEnabled) {
                GLSMPerfDebug.recordFencePoll(fenceSource, perfStart, GLSMPerfDebug.now());
            }
            final int bytes = fences.firstBytes();
            if (!fences.dequeueIfSignaled(status)) break;
            GLSMBuffers.glDeleteSync(fenceId);
            remaining += bytes;
            if (perfDebugEnabled) {
                GLSMPerfDebug.recordFenceReclaim(bytes);
            }
        }
    }

    private boolean syncOldest() {
        final long fenceId = fences.firstId();
        final int bytes = fences.firstBytes();
        final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
        final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.STREAM_FENCE_WAIT) : 0L;
        final long deadline = System.nanoTime() + SYNC_WAIT_TOTAL_NANOS;
        long remainingNanos = SYNC_WAIT_TOTAL_NANOS;
        int status;
        try {
            do {
                status = GLSMBuffers.glClientWaitSync(fenceId, GL32.GL_SYNC_FLUSH_COMMANDS_BIT,
                    Math.min(SYNC_WAIT_SLICE_NANOS, remainingNanos));
                remainingNanos = deadline - System.nanoTime();
            } while (status == GL32.GL_TIMEOUT_EXPIRED && remainingNanos > 0);
        } finally {
            GLSMPerfDebug.end(GLSMPerfDebug.Stage.STREAM_FENCE_WAIT, perfStart);
        }
        if (!fences.dequeueIfSignaled(status)) {
            GLStateManager.LOGGER.warn("Streaming ring fence wait did not signal (status=0x{}), retaining {} bytes",
                Integer.toHexString(status), bytes);
            return false;
        }
        GLSMBuffers.glDeleteSync(fenceId);
        forcedReclaims++;
        remaining += bytes;
        if (perfDebugEnabled) {
            GLSMPerfDebug.recordFenceReclaim(bytes);
        }
        reclaim();
        return true;
    }

    void endFrame() {
        fence();
        reclaim();
    }

    long address() { return mappedAddress; }
    ByteBuffer mapped() { return mappedBuffer; }
    int bufferId() { return bufferId; }
    int capacity() { return capacity; }
    int remaining() { return remaining; }
    int linearRemaining(int alignment) {
        final int start = (writePos + alignment - 1) / alignment * alignment;
        return Math.max(0, capacity - start);
    }
    int wraps() { return wraps; }
    int fencesIssued() { return fencesIssued; }
    static long totalFencesIssued() { return totalFencesIssued; }
    int forcedReclaims() { return forcedReclaims; }

    void destroy() {
        while (!fences.isEmpty()) {
            GLSMBuffers.glDeleteSync(fences.firstId());
            fences.dequeue();
        }
        if (bufferId != 0) {
            if (mappedBuffer != null) {
                GLSMBuffers.glBindBuffer(target, bufferId);
                GLSMBuffers.glUnmapBuffer(target);
                GLSMBuffers.glBindBuffer(target, 0);
            }
            GLSMBuffers.glDeleteBuffers(bufferId);
            bufferId = 0;
        }
    }
}
