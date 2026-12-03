package com.gtnewhorizons.angelica.glsm.streaming;

/** Owns backend-native instance storage and the lifetime of ranges available for redraw. */
public interface InstanceUploadBuffer {
    /** Matches the existing instance capacity while leaving allocation to each backend. */
    int DEFAULT_CAPACITY = 16 * 1024 * 1024;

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
