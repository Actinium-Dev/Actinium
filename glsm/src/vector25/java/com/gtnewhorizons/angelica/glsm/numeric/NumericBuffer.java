package com.gtnewhorizons.angelica.glsm.numeric;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;

/** Caches one full-capacity view until the owning buffer's storage is replaced. */
public final class NumericBuffer {
    private ByteBuffer buffer;
    private MemorySegment segment;

    /** Rebinds after storage replacement; position and limit changes keep the same binding. */
    public void bind(ByteBuffer buffer) {
        if (this.buffer == buffer) return;
        this.buffer = buffer;
        segment = NumericKernels.isVectorized()
            ? MemorySegment.ofBuffer(buffer.position() == 0 && buffer.limit() == buffer.capacity()
                ? buffer : buffer.duplicate().clear())
            : null;
    }

    /** Returns caller-owned storage without changing its position, limit or ownership. */
    public ByteBuffer buffer() { return buffer; }

    /** Releases the borrowed storage reference before the owner discards or frees it. */
    public void clear() {
        buffer = null;
        segment = null;
    }

    MemorySegment segment() { return segment; }
}
