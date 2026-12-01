package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class PersistentStreamingBuffer implements InstanceUploadBuffer {

    public static final int DEFAULT_CAPACITY = InstanceUploadBuffer.DEFAULT_CAPACITY;

    private final GlStreamingRing ring;

    private PersistentStreamingBuffer(GlStreamingRing ring) {
        this.ring = ring;
    }

    public static PersistentStreamingBuffer createOrNull(int capacity) {
        return createOrNull(capacity, SystemProperties.FORCE_ORPHAN_STREAMING);
    }

    public static PersistentStreamingBuffer createOrNull(int capacity, boolean forceOrphan) {
        return createOrNull(capacity, forceOrphan, FenceSource.UNATTRIBUTED);
    }

    /** Creates a streaming buffer whose fence polls are attributed to the supplied owner. */
    public static PersistentStreamingBuffer createOrNull(int capacity, FenceSource fenceSource) {
        return createOrNull(capacity, SystemProperties.FORCE_ORPHAN_STREAMING, fenceSource);
    }

    private static PersistentStreamingBuffer createOrNull(int capacity, boolean forceOrphan, FenceSource fenceSource) {
        final GlStreamingRing ring = GlStreamingRing.create(GL15.GL_ARRAY_BUFFER, capacity, forceOrphan, fenceSource);
        return ring == null ? null : new PersistentStreamingBuffer(ring);
    }

    public int upload(ByteBuffer data, int vertexStride) {
        return upload(data, vertexStride, 1);
    }

    public int upload(ByteBuffer data, int vertexStride, int vertexAlignment) {
        final int size = data.remaining();
        final long offset = reserve(size, vertexStride * vertexAlignment);
        if (offset < 0) return -1;
        memCopy(memAddress0(data) + data.position(), address(offset), size);
        commit(offset, size);
        return (int) (offset / vertexStride);
    }

    /** Reserves bytes with the requested byte alignment, returning -1 when the ring cannot fit them. */
    public long reserve(int bytes, int alignment) {
        return ring.reserve(bytes, alignment);
    }

    /** Returns the native write address of a reserved byte offset. */
    public long address(long offset) {
        return ring.address() + offset;
    }

    /** Publishes a completed write to the backend before the reserved range is drawn. */
    public void commit(long offset, int bytes) {
        RENDER_BACKEND.onPersistentBufferWrite(ring.bufferId(), offset, bytes);
    }

    public int getBufferId() { return ring.bufferId(); }
    public int getCapacity() { return ring.capacity(); }
    public int getRemaining() { return ring.remaining(); }
    public int getFencesIssued() { return ring.fencesIssued(); }
    @Override
    public int getEpoch() { return ring.fencesIssued() & Integer.MAX_VALUE; }
    public int getForcedReclaims() { return ring.forcedReclaims(); }
    public int getWraps() { return ring.wraps(); }
    public static long getFencesIssuedByAllRings() { return GlStreamingRing.totalFencesIssued(); }

    ByteBuffer getMappedBuffer() { return ring.mapped(); }

    public void endFrame() {
        ring.endFrame();
    }

    public void destroy() {
        ring.destroy();
    }
}
