package com.gtnewhorizons.angelica.sdlgpu.resource;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/** Shares one GPU command download across geometry draws until the buffer is written again. */
public final class IndirectReadbackSnapshots implements AutoCloseable {
    /** Submits preceding writes and downloads the requested GPU buffer range. */
    @FunctionalInterface
    public interface Download {
        /** Advances destination by size bytes after the download completes. */
        void read(long handle, int offset, int size, ByteBuffer destination);
    }

    private final Download download;
    private final Int2ObjectOpenHashMap<Snapshot> snapshots = new Int2ObjectOpenHashMap<>();

    public IndirectReadbackSnapshots(Download download) {
        this.download = download;
    }

    /** Copies a command range, downloading the entire store on the first read after a write. */
    public synchronized void read(int buffer, long handle, int size, int offset, ByteBuffer destination) {
        int length = destination.remaining();
        if (offset < 0 || length > size || offset > size - length)
            throw new IllegalArgumentException("Indirect read exceeds buffer " + buffer);
        if (length == 0) return;
        Snapshot snapshot = snapshots.computeIfAbsent(buffer, ignored -> new Snapshot());
        if (snapshot.handle != handle || snapshot.size != size) snapshot.valid = false;
        if (!snapshot.valid) {
            if (snapshot.bytes == null || snapshot.bytes.capacity() < size) {
                ByteBuffer replacement = MemoryUtil.memAlloc(size);
                MemoryUtil.memFree(snapshot.bytes);
                snapshot.bytes = replacement;
            }
            snapshot.bytes.clear().limit(size);
            download.read(handle, 0, size, snapshot.bytes);
            if (snapshot.bytes.position() != size)
                throw new IllegalStateException("Incomplete indirect command snapshot for buffer " + buffer);
            snapshot.bytes.flip();
            snapshot.handle = handle;
            snapshot.size = size;
            snapshot.valid = true;
        }
        int position = destination.position();
        destination.put(position, snapshot.bytes, offset, length);
        destination.position(position + length);
    }

    /** Preserves reusable storage while making subsequent draws observe new contents. */
    public synchronized void invalidate(int buffer) {
        Snapshot snapshot = snapshots.get(buffer);
        if (snapshot != null) snapshot.valid = false;
    }

    /** Covers deferred compute writes whose captured native bindings differ from the current GL bindings. */
    public synchronized void invalidateHandle(long handle) {
        for (Snapshot snapshot : snapshots.values()) {
            if (snapshot.handle == handle) snapshot.valid = false;
        }
    }

    /** Releases storage when the GL buffer is deleted or its store is replaced. */
    public synchronized void release(int buffer) {
        Snapshot snapshot = snapshots.remove(buffer);
        if (snapshot != null) MemoryUtil.memFree(snapshot.bytes);
    }

    @Override
    public synchronized void close() {
        for (Snapshot snapshot : snapshots.values()) MemoryUtil.memFree(snapshot.bytes);
        snapshots.clear();
    }

    private static final class Snapshot {
        ByteBuffer bytes;
        long handle;
        int size;
        boolean valid;
    }
}
