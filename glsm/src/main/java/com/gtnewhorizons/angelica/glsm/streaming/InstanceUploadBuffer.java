package com.gtnewhorizons.angelica.glsm.streaming;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;

/** Owns backend-native vertex or instance storage and the lifetime of ranges available for redraw. */
public interface InstanceUploadBuffer {
    /** Matches the existing instance capacity while leaving allocation to each backend. */
    int DEFAULT_CAPACITY = 16 * 1024 * 1024;

    /** Copies direct vertex data and returns the first aligned vertex, or -1 if it does not fit. */
    default int upload(ByteBuffer data, int vertexStride, int vertexAlignment) {
        if (!data.isDirect()) throw new IllegalArgumentException("Vertex uploads require a direct buffer");
        final int size = data.remaining();
        final long offset = reserve(size, vertexStride * vertexAlignment);
        if (offset < 0) return -1;
        memCopy(memAddress(data), address(offset), size);
        commit(offset, size);
        return (int) (offset / vertexStride);
    }

    /** Reserves a byte-aligned range, or returns -1 when it exceeds this buffer's capacity. */
    long reserve(int bytes, int alignment);

    /** Returns the write address until commit; no backend commands may run between these calls. */
    long address(long offset);

    /** Publishes a completed range before any draw reads it. */
    void commit(long offset, int bytes);

    /** Returns the GLSM buffer name used by instance attributes. */
    int getBufferId();

    /** Changes whenever an earlier committed range may no longer be redrawn. */
    int getEpoch();

    /** Ends the caller's frame and releases an unfinished reservation. */
    void endFrame();

    /** Releases the owned GPU storage. */
    void destroy();
}
