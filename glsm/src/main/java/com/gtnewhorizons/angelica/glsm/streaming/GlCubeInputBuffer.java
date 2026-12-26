package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Holds one combined part/reference reservation through its complete CPU write. */
final class GlCubeInputBuffer {
    private final RenderBackend backend;
    private final GlStreamingRing ring;
    private final int capacity;
    private final int partAlignment;
    private final int referenceAlignment;
    private final boolean deferDrawFences;
    private boolean freshBatch = true;
    private long copiedBytes;
    private ByteBuffer staging;
    private int orphan;
    private int orphanCapacity;
    private int orphanPosition;
    private boolean orphanNextFrame;
    private final IntArrayList retiredOrphans = new IntArrayList();
    private long retiredOrphanBytes;
    private int buffer;
    private int epoch;
    private long partOffset;
    private long referenceOffset;

    GlCubeInputBuffer(RenderBackend backend, int capacity, int partAlignment, int referenceAlignment) {
        this(backend, capacity, partAlignment, referenceAlignment, false);
    }

    GlCubeInputBuffer(RenderBackend backend, int capacity, int partAlignment, int referenceAlignment, boolean deferDrawFences) {
        this.backend = backend;
        this.capacity = capacity;
        this.partAlignment = partAlignment;
        this.referenceAlignment = referenceAlignment;
        this.deferDrawFences = deferDrawFences;
        ring = GlStreamingRing.create(GL43.GL_SHADER_STORAGE_BUFFER, capacity,
            SystemProperties.FORCE_ORPHAN_STREAMING, FenceSource.ENTITY_INSTANCES);
    }

    void prepare(int partBytes, int referenceBytes, GpuCubeInputWriter writer) {
        final int referenceStart = align(partBytes, referenceAlignment);
        final int bytes = Math.addExact(referenceStart, referenceBytes);
        final long offset = reserve(bytes);
        freshBatch = false;
        if (offset >= 0) {
            final long address = ring.address() + offset;
            writer.write(address, address + referenceStart);
            buffer = ring.bufferId();
            partOffset = offset;
            referenceOffset = offset + referenceStart;
            backend.onPersistentBufferWrite(buffer, offset, bytes);
            return;
        }
        if (staging == null || staging.capacity() < bytes) {
            final int size = Math.max(bytes, staging == null ? 4096 : Math.multiplyExact(staging.capacity(), 2));
            staging = staging == null ? memAlloc(size) : memRealloc(staging, size);
        }
        writer.write(memAddress0(staging), memAddress0(staging) + referenceStart);
        staging.position(0).limit(bytes);
        int destination = align(orphanPosition, partAlignment);
        if (orphan == 0 || bytes > orphanCapacity - destination) {
            if (orphan != 0) {
                retiredOrphans.add(orphan);
                retiredOrphanBytes += orphanCapacity;
            }
            orphan = backend.genBuffers();
            orphanCapacity = Math.max(bytes, (int) Math.min(capacity, Math.max(4096L, (long) orphanCapacity * 2)));
            destination = 0;
            orphanNextFrame = true;
        }
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, orphan);
        if (orphanNextFrame) {
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, orphanCapacity, GL15.GL_STREAM_DRAW);
            orphanNextFrame = false;
        }
        backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, destination, staging);
        copiedBytes += bytes;
        buffer = orphan;
        partOffset = destination;
        referenceOffset = destination + referenceStart;
        orphanPosition = destination + bytes;
    }

    private long reserve(int bytes) {
        if (ring == null) return -1;
        final int wraps = ring.wraps();
        final int fences = ring.fencesIssued();
        final long offset;
        if (deferDrawFences) {
            // Only the first prepare follows all consumers of the previous batch, including replays.
            offset = freshBatch ? ring.reserveAfterDraws(bytes, partAlignment)
                : ring.reserveUnfenced(bytes, partAlignment);
        } else {
            offset = ring.reserve(bytes, partAlignment);
        }
        if (wraps != ring.wraps() || (deferDrawFences && fences != ring.fencesIssued())) epoch++;
        return offset;
    }

    private static int align(int bytes, int alignment) {
        return Math.multiplyExact((Math.addExact(bytes, alignment - 1)) / alignment, alignment);
    }

    int bufferId() { return buffer; }
    long partOffset() { return partOffset; }
    long referenceOffset() { return referenceOffset; }
    int epoch() { return epoch; }
    int capacityBytes() { return capacity; }
    int availableBytes() {
        if (freshBatch) return capacity;
        return ring != null && buffer == ring.bufferId() ? ring.linearRemaining(partAlignment)
            : Math.max(0, orphanCapacity - align(orphanPosition, partAlignment));
    }
    int inputBytes(int partCount, int cubeCount) {
        return Math.addExact(align(Math.multiplyExact(partCount, GpuCubeLayout.PART_STRIDE), referenceAlignment),
            Math.multiplyExact(cubeCount, GpuCubeLayout.REFERENCE_STRIDE));
    }
    long copiedBytes() { return copiedBytes; }

    void finishDraws() {
        freshBatch = true;
    }

    long allocatedBytes() {
        return (ring == null ? 0L : capacity) + orphanCapacity + retiredOrphanBytes
            + (staging == null ? 0L : staging.capacity());
    }

    void endFrame() {
        if (ring != null) ring.endFrame();
        final var size = retiredOrphans.size();
        final var array = retiredOrphans.elements();
        for (int i = 0; i < size; i++) GLSMBuffers.glDeleteBuffers(array[i]);
        retiredOrphans.clear();
        retiredOrphanBytes = 0;
        orphanPosition = 0;
        orphanNextFrame = true;
        freshBatch = true;
        epoch++;
    }

    void destroy() {
        if (ring != null) ring.destroy();
        if (orphan != 0) GLSMBuffers.glDeleteBuffers(orphan);
        final var size = retiredOrphans.size();
        final var array = retiredOrphans.elements();
        for (int i = 0; i < size; i++) GLSMBuffers.glDeleteBuffers(array[i]);
        memFree(staging);
    }
}
