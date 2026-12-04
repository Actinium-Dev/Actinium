package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.OrphanStreamingBuffer;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class InstanceRing {

    private InstanceUploadBuffer uploadBuffer;
    private OrphanStreamingBuffer orphanRing;
    private boolean initialized;
    private boolean lastUploadKept;
    private int bufferId;
    private long reservedOffset;
    private int reservedBytes = -1;

    private void initialize() {
        if (!initialized) {
            initialized = true;
            uploadBuffer = RENDER_BACKEND.createInstanceUploadBuffer(InstanceUploadBuffer.DEFAULT_CAPACITY);
        }
    }

    /** Reserves mapped storage for direct gathering, or returns zero to use staging. */
    public long reserve(int bytes, int stride) {
        initialize();
        lastUploadKept = false;
        reservedBytes = -1;
        if (uploadBuffer == null) return 0;
        final long offset = uploadBuffer.reserve(bytes, stride);
        if (offset < 0) return 0;
        reservedOffset = offset;
        reservedBytes = bytes;
        return uploadBuffer.address(offset);
    }

    /** Publishes the completed mapped write and returns its byte offset for instance attributes. */
    public long commit() {
        final int bytes = reservedBytes;
        if (bytes < 0) throw new IllegalStateException("No instance range reserved");
        reservedBytes = -1;
        uploadBuffer.commit(reservedOffset, bytes);
        bufferId = uploadBuffer.getBufferId();
        lastUploadKept = true;
        return reservedOffset;
    }

    public long upload(ByteBuffer data, int stride) {
        final long address = reserve(data.remaining(), stride);
        if (address != 0) {
            memCopy(memAddress0(data) + data.position(), address, data.remaining());
            return commit();
        }
        if (orphanRing == null) orphanRing = new OrphanStreamingBuffer();
        orphanRing.upload(data);
        bufferId = orphanRing.getBufferId();
        lastUploadKept = false;
        return 0;
    }

    public int keptUploadsEpoch() {
        if (!lastUploadKept || uploadBuffer == null) return -1;
        return uploadBuffer.getEpoch();
    }

    public int bufferId() {
        return bufferId;
    }

    public void endFrame() {
        reservedBytes = -1;
        if (uploadBuffer != null) {
            uploadBuffer.endFrame();
        }
    }

    public void delete() {
        if (uploadBuffer != null) {
            uploadBuffer.destroy();
            uploadBuffer = null;
        }
        if (orphanRing != null) {
            orphanRing.destroy();
            orphanRing = null;
        }
        initialized = false;
        lastUploadKept = false;
        reservedBytes = -1;
        bufferId = 0;
    }
}
