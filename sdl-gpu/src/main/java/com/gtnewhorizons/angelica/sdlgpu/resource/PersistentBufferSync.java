package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.nio.ByteBuffer;

public final class PersistentBufferSync {
    /** Publishes flushed bytes using the command order of the current context. */
    public interface UploadSink {
        /** Consumes the snapshot before returning so callers may release its storage. */
        void write(int glId, long handle, long offset, ByteBuffer snapshot);
    }

    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final UploadSink sink;

    private final ThreadLocal<Snapshot> snapshotTL = ThreadLocal.withInitial(Snapshot::new);

    public PersistentBufferSync(FrameManager frameManager, ResourceManager resourceManager, UploadSink sink) {
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.sink = sink;
    }

    private int processDirtyPersistentRegions() {
        if (!resourceManager.hasDirtyPersistentRegions()) return 0;
        final Snapshot snap = snapshotTL.get();
        final IntArrayList keys = snap.keys;
        final ObjectArrayList<PersistentMapping> vals = snap.vals;
        final int version = resourceManager.getMappingsVersion();
        if (snap.version != version) {
            resourceManager.snapshotPersistentMappingsInto(keys, vals);
            snap.version = version;
        }
        final int n = keys.size();
        int enqueued = 0;
        final var keysArray = keys.elements();
        final Object[] valsArray = vals.elements();
        for (int i = 0; i < n; i++) {
            final PersistentMapping pm = ((PersistentMapping) valsArray[i]);
            if (!pm.isDirty()) continue;
            if (consumeDirtyRange(keysArray[i], pm)) enqueued++;
        }
        return enqueued;
    }

    public boolean consumeDirtyRange(int glId, PersistentMapping pm) {
        final long handle;
        final long offset;
        final ByteBuffer bytes;
        resourceManager.beginPersistentDrain();
        try {
            if (resourceManager.getPersistentMapping(glId) != pm) return false;
            final long range = pm.claimDirty();
            if (PersistentMapping.isClean(range)) return false;
            resourceManager.clearPersistentDirty();
            final int first = Math.toIntExact(PersistentMapping.rangeOffset(range));
            final int size = Math.toIntExact(PersistentMapping.rangeSize(range));
            offset = pm.offset + first;
            handle = resourceManager.getBufferHandle(glId);
            bytes = MemoryUtilities.memAlloc(size);
            MemoryUtilities.memCopy(MemoryUtilities.memAddress0(pm.staging) + first, MemoryUtilities.memAddress(bytes), size);
        } finally {
            resourceManager.endPersistentDrain();
        }
        try {
            if (RenderProfiling.isEnabled()) frameManager.notePersistentDrain();
            sink.write(glId, handle, offset, bytes);
        } finally {
            MemoryUtilities.memFree(bytes);
        }
        return true;
    }

    public boolean onPersistentBufferWrite(int glId, long offset, long size) {
        final PersistentMapping pm = resourceManager.getPersistentMapping(glId);
        if (pm == null || size == 0) return true;
        if (offset < 0 || size < 0 || offset > pm.length || size > pm.length - offset) return false;
        if (pm.markDirty(offset, size)) {
            resourceManager.trackPersistentDirty();
        }
        consumeDirtyRange(glId, pm);
        return true;
    }

    public void uploadDirtyPersistentRegion() {
        processDirtyPersistentRegions();
    }

    public int enqueueDirtyPersistentRegions() {
        return processDirtyPersistentRegions();
    }

    private static final class Snapshot {
        final IntArrayList keys = new IntArrayList();
        final ObjectArrayList<PersistentMapping> vals = new ObjectArrayList<>();
        int version = -1;
    }

    public static void mirrorPersistentCopy(PersistentMapping src, long readOffset, PersistentMapping dst, long writeOffset, long size) {
        if (!src.covers(readOffset, size) || !dst.covers(writeOffset, size)) return;
        ByteRegionCopy.copyByteRegion(src.staging, (int) src.stagingIndex(readOffset), dst.staging, (int) dst.stagingIndex(writeOffset), (int) size);
    }

    public void mirrorEboShadow(int glId, ByteBuffer src, int dstOffset, int len) {
        ByteBuffer shadow = resourceManager.getEboShadow(glId);
        final int requiredCap = dstOffset + len;
        if (shadow == null || shadow.capacity() < requiredCap) {
            final int growHint;
            if (dstOffset == 0) growHint = len;
            else if (shadow == null) growHint = requiredCap;
            else growHint = shadow.capacity() * 2;
            shadow = resourceManager.getOrAllocEboShadow(glId, Math.max(requiredCap, growHint));
        }
        ByteRegionCopy.copyByteRegion(src, src.position(), shadow, dstOffset, len);
        shadow.position(0);
        resourceManager.bumpEboShadowVersion(glId);
        resourceManager.invalidateSplitCacheFor(glId);
    }
}
