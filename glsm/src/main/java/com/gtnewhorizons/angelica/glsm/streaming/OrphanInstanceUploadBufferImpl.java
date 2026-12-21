package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

/** Supplies writable upload ranges on contexts without persistent buffer storage. */
public final class OrphanInstanceUploadBufferImpl implements InstanceUploadBuffer {
    private final int capacity;
    private final int buffer;
    private final ByteBuffer staging;
    private int cursor;
    private int reservedOffset;
    private int reservedBytes = -1;
    private int epoch;

    public OrphanInstanceUploadBufferImpl(int capacity) {
        this.capacity = capacity;
        staging = memAlloc(capacity);
        buffer = GLSMBuffers.glGenBuffers();
        allocate();
    }

    private void allocate() {
        final int previous = GLSMBuffers.getBoundCopyWriteBuffer();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, capacity, GL15.GL_STREAM_DRAW);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previous);
    }

    @Override
    public long reserve(int bytes, int alignment) {
        if (reservedBytes >= 0) throw new IllegalStateException("An upload range is already reserved");
        if (bytes > capacity) return -1;
        int offset = (cursor + alignment - 1) / alignment * alignment;
        if ((long) offset + bytes > capacity) {
            allocate();
            offset = 0;
            epoch++;
        }
        reservedOffset = offset;
        reservedBytes = bytes;
        cursor = offset + bytes;
        return offset;
    }

    @Override
    public long address(long offset) {
        if (reservedBytes < 0 || offset != reservedOffset) {
            throw new IllegalStateException("No matching upload range reserved");
        }
        return memAddress0(staging) + reservedOffset;
    }

    @Override
    public void commit(long offset, int bytes) {
        if (offset != reservedOffset || bytes != reservedBytes) {
            throw new IllegalStateException("Upload range differs from its reservation");
        }
        staging.position(reservedOffset).limit(reservedOffset + bytes);
        final int previous = GLSMBuffers.getBoundCopyWriteBuffer();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, buffer);
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, offset, staging);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previous);
        staging.clear();
        reservedBytes = -1;
    }

    @Override
    public int getBufferId() { return buffer; }

    @Override
    public int getEpoch() { return epoch; }

    @Override
    public void endFrame() { reservedBytes = -1; }

    @Override
    public void destroy() {
        GLSMBuffers.glDeleteBuffers(buffer);
        memFree(staging);
    }
}
