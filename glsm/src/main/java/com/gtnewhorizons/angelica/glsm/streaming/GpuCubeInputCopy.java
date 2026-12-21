package com.gtnewhorizons.angelica.glsm.streaming;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;

/** Reuses the legacy buffer entry point without allocating a captured writer per submission. */
public final class GpuCubeInputCopy implements GpuCubeInputWriter {
    private ByteBuffer parts;
    private ByteBuffer references;

    /** Borrows two source views until the matching preparation has completed. */
    public void set(ByteBuffer parts, int partCount, ByteBuffer references, int cubeCount) {
        if (parts.remaining() != Math.multiplyExact(partCount, GpuCubeLayout.PART_STRIDE)
            || references.remaining() != Math.multiplyExact(cubeCount, GpuCubeLayout.REFERENCE_STRIDE)) {
            throw new IllegalArgumentException("Cube input counts do not match their buffers");
        }
        this.parts = parts;
        this.references = references;
    }

    @Override
    public void write(long partAddress, long referenceAddress) {
        memCopy(memAddress(parts), partAddress, parts.remaining());
        memCopy(memAddress(references), referenceAddress, references.remaining());
    }

    /** Releases the borrowed views after preparation or a failed write. */
    public void clear() {
        parts = null;
        references = null;
    }
}
