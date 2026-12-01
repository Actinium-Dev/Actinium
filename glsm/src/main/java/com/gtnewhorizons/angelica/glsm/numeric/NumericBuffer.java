package com.gtnewhorizons.angelica.glsm.numeric;

import java.nio.ByteBuffer;

/** Retains a buffer's runtime-specific numeric view for the lifetime of its owning storage. */
public final class NumericBuffer {
    private ByteBuffer buffer;

    /** Rebinds after storage replacement; position and limit changes keep the same binding. */
    public void bind(ByteBuffer buffer) {
        this.buffer = buffer;
    }

    /** Returns caller-owned storage without changing its position, limit or ownership. */
    public ByteBuffer buffer() { return buffer; }

    /** Releases the borrowed storage reference before the owner discards or frees it. */
    public void clear() { buffer = null; }
}
