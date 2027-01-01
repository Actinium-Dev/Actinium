package dhj.embeddedt.embeddium.impl.render.culling;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import dhj.embeddedt.embeddium.impl.render.chunk.LocalSectionIndex;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.TerrainCommands;
import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferArena;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.ChunkPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataUnsafe;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.IdentityHashMap;

/**
 * Host-side mirror of the section metadata the compute cull pass reads.
 *
 * <p>Every section that the terrain builder publishes gets one fixed slot, and the slot is what a visible-list entry
 * names. A row records the section origin, its slice mask, the vertex fence post of every facing plus the terminator
 * the last facing ends at, and the base element index of its sorted index range. The mirror is uploaded as one
 * shader-storage buffer whenever a section changes, so the dispatch never walks render data itself.
 */
public final class SectionMetaBuffer {
    private static final int INITIAL_CAPACITY = 16384;

    /** Bytes of one section row; the shader's std430 {@code Section} struct is laid out to match. */
    public static final int BYTES_PER_SECTION = 64;
    public static final int FACING_COUNT = 7;
    public static final int POST_COUNT = FACING_COUNT + 1;

    public static final int OFFSET_SLICE_MASK = 12;
    public static final int OFFSET_POSTS = 16;
    public static final int OFFSET_FIRST_INDEX_BASE = 48;

    private final Long2IntOpenHashMap keyToSlot = new Long2IntOpenHashMap();
    private final IntArrayList freeSlots = new IntArrayList();
    private @Nullable IdentityHashMap<Object, OwnedSlots> ownedSlots;

    private static final class OwnedSlots {
        final int[] entries = new int[RenderRegion.REGION_SIZE];
        long revision;

        OwnedSlots() {
            Arrays.fill(entries, -1);
        }
    }

    private ByteBuffer mirror;
    private ByteBuffer mirrorView;
    private int capacity;
    private int highWaterMark;
    private boolean dirty;
    private long uploadRevision;
    private volatile long mutationRevision;
    private boolean resetWhenIdle;

    public SectionMetaBuffer() {
        this.keyToSlot.defaultReturnValue(-1);
    }

    private static long sectionKey(int passIndex, int sectionOriginX, int sectionOriginY, int sectionOriginZ) {
        final long p = ((long) passIndex) & 0x7L;
        final long sx = ((long) (sectionOriginX >> 4)) & 0x3FFFFFL;
        final long sy = ((long) (sectionOriginY >> 4)) & 0xFFFFL;
        final long sz = ((long) (sectionOriginZ >> 4)) & 0x7FFFFFL;
        return (p << 61) | (sx << 39) | (sy << 23) | sz;
    }

    /**
     * Publishes one section row and returns its slot, or {@code -1} when the section has no mesh data.
     */
    public synchronized int update(int passIndex, int regionOriginX, int regionOriginY, int regionOriginZ, int localSectionIndex,
                                   long dataPtr, int sliceMask, SectionRenderDataUnsafe.Strategy layout, ChunkPrimitiveType primitiveType) {
        if (dataPtr == 0L) {
            return -1;
        }
        final int sectionOriginX = regionOriginX + (LocalSectionIndex.unpackX(localSectionIndex) << 4);
        final int sectionOriginY = regionOriginY + (LocalSectionIndex.unpackY(localSectionIndex) << 4);
        final int sectionOriginZ = regionOriginZ + (LocalSectionIndex.unpackZ(localSectionIndex) << 4);
        final long key = sectionKey(passIndex, sectionOriginX, sectionOriginY, sectionOriginZ);
        int slot = this.keyToSlot.get(key);
        if (slot < 0) {
            slot = this.allocateSlot();
            this.keyToSlot.put(key, slot);
        }
        this.writeSlot(slot, sectionOriginX, sectionOriginY, sectionOriginZ, dataPtr, sliceMask, layout, primitiveType);
        this.dirty = true;
        this.mutationRevision++;
        return slot;
    }

    /**
     * Releases the slot of one section.
     */
    public synchronized void remove(int passIndex, int regionOriginX, int regionOriginY, int regionOriginZ, int localSectionIndex) {
        if (this.mirror == null) {
            return;
        }
        final int sectionOriginX = regionOriginX + (LocalSectionIndex.unpackX(localSectionIndex) << 4);
        final int sectionOriginY = regionOriginY + (LocalSectionIndex.unpackY(localSectionIndex) << 4);
        final int sectionOriginZ = regionOriginZ + (LocalSectionIndex.unpackZ(localSectionIndex) << 4);
        final long key = sectionKey(passIndex, sectionOriginX, sectionOriginY, sectionOriginZ);
        final int slot = this.keyToSlot.remove(key);
        if (slot < 0) {
            return;
        }
        this.zeroSlot(slot);
        this.freeSlots.add(slot);
        this.dirty = true;
        this.mutationRevision++;
        if (this.resetWhenIdle && this.keyToSlot.isEmpty() && this.ownedSlots.isEmpty()) reset();
    }

    /** Two live renderers may have the same pass and coordinates but bind different geometry pages. */
    public synchronized int updateOwned(Object owner, int x, int y, int z, int index, long data, int mask,
                                        SectionRenderDataUnsafe.Strategy layout, ChunkPrimitiveType primitive) {
        if (ownedSlots == null) ownedSlots = new IdentityHashMap<>();
        var slots = ownedSlots.computeIfAbsent(owner, key -> new OwnedSlots());
        int slot = slots.entries[index];
        if (slot < 0) slots.entries[index] = slot = allocateSlot();
        writeSlot(slot, x, y, z, data, mask, layout, primitive);
        dirty = true;
        slots.revision = ++mutationRevision;
        return slot;
    }

    /** Remove only the row belonging to this storage, even if its region id has since been reused. */
    public synchronized void removeOwned(Object owner, int index) {
        var slots = ownedSlots == null ? null : ownedSlots.get(owner);
        if (slots == null || slots.entries[index] < 0) return;
        int slot = slots.entries[index];
        slots.entries[index] = -1;
        zeroSlot(slot);
        freeSlots.add(slot);
        dirty = true;
        slots.revision = ++mutationRevision;
    }

    /** A reset can recycle a numeric slot before another renderer notices its cached slot is stale. */
    public synchronized boolean owns(Object owner, int index, int slot) {
        var slots = ownedSlots == null ? null : ownedSlots.get(owner);
        return slot >= 0 && slots != null && slots.entries[index] == slot;
    }

    /** Resolve the storage once for all entries of a draw, without running client code under the mirror lock. */
    public synchronized boolean ownsBatch(SectionRenderDataStorage owner, TerrainCommands commands) {
        var slots = ownedSlots == null ? null : ownedSlots.get(owner);
        int[] published = owner.getSlotCache();
        return slots != null && published != null && commands.matchesComputeSlots(this, slots.entries, published, slots.revision);
    }

    /** Combine draw membership and mirror ownership in one traversal. Only native identity checks run under the lock. */
    public synchronized boolean matchesDrawBatch(SectionRenderDataStorage owner, TerrainCommands commands,
                                                 ChunkRenderList list, GlBufferArena page, int vertexBuffer,
                                                 @Nullable GlBufferArena indexArena, int indexBuffer) {
        var slots = ownedSlots == null ? null : ownedSlots.get(owner);
        int[] published = owner.getSlotCache();
        return slots != null && published != null && commands.matchesMembers(list, page, vertexBuffer,
            indexArena, indexBuffer, slots.entries, published);
    }

    /** An unrelated storage's upload does not change the slot ownership of this storage. */
    public synchronized long ownerRevision(SectionRenderDataStorage owner) {
        var slots = ownedSlots == null ? null : ownedSlots.get(owner);
        return slots == null ? 0 : slots.revision;
    }

    /** Used after extension callbacks to detect slot changes even when the mirror has not been uploaded yet. */
    public long mutationRevision() {
        return mutationRevision;
    }

    public synchronized void releaseOwner(Object owner) {
        if (ownedSlots == null) return;
        var slots = ownedSlots.remove(owner);
        if (slots == null) return;
        mutationRevision++;
        for (int slot : slots.entries) {
            if (slot >= 0) {
                zeroSlot(slot);
                freeSlots.add(slot);
                dirty = true;
            }
        }
        if (resetWhenIdle && ownedSlots.isEmpty() && keyToSlot.isEmpty()) reset();
    }

    /** A world unload can leave another renderer's owned rows in use. */
    synchronized void worldUnloaded() {
        if (ownedSlots == null || ownedSlots.isEmpty()) reset();
        else resetWhenIdle = true;
    }

    private int allocateSlot() {
        if (!this.freeSlots.isEmpty()) {
            return this.freeSlots.removeInt(this.freeSlots.size() - 1);
        }
        if (this.mirror == null) {
            this.grow(INITIAL_CAPACITY);
        } else if (this.highWaterMark >= this.capacity) {
            this.grow(this.capacity * 2);
        }
        return this.highWaterMark++;
    }

    private void grow(int newCapacity) {
        final int newSize = newCapacity * BYTES_PER_SECTION;
        final ByteBuffer next = MemoryUtilities.memAlloc(newSize).order(ByteOrder.nativeOrder());
        if (this.mirror != null) {
            this.mirror.position(0).limit(this.highWaterMark * BYTES_PER_SECTION);
            next.put(this.mirror);
            this.mirrorView = null;
            MemoryUtilities.memFree(this.mirror);
        }
        next.position(0);
        next.limit(newSize);
        this.mirror = next;
        this.mirrorView = this.mirror.duplicate().order(ByteOrder.nativeOrder());
        this.capacity = newCapacity;
    }

    private void writeSlot(int slot, int sectionOriginX, int sectionOriginY, int sectionOriginZ, long dataPtr, int sliceMask,
                           SectionRenderDataUnsafe.Strategy layout, ChunkPrimitiveType primitiveType) {
        final int base = slot * BYTES_PER_SECTION;
        this.mirror.putInt(base + 0, sectionOriginX);
        this.mirror.putInt(base + 4, sectionOriginY);
        this.mirror.putInt(base + 8, sectionOriginZ);
        this.mirror.putInt(base + OFFSET_SLICE_MASK, sliceMask);
        for (int facing = 0; facing < FACING_COUNT; facing++) {
            this.mirror.putInt(base + OFFSET_POSTS + facing * 4, layout.getVertexOffset(dataPtr, facing));
        }
        this.mirror.putInt(base + OFFSET_POSTS + FACING_COUNT * 4, layout.getRunVertexEnd(dataPtr, FACING_COUNT - 1, primitiveType));
        this.mirror.putInt(base + OFFSET_FIRST_INDEX_BASE, layout.getIndexOffset(dataPtr, 0) / 4);
        this.mirror.putInt(base + 52, 0);
        this.mirror.putInt(base + 56, 0);
        this.mirror.putInt(base + 60, 0);
    }

    private void zeroSlot(int slot) {
        final int base = slot * BYTES_PER_SECTION;
        for (int offset = 0; offset < BYTES_PER_SECTION; offset += 4) {
            this.mirror.putInt(base + offset, 0);
        }
    }

    synchronized boolean isDirty() {
        return this.dirty;
    }

    synchronized long uploadRevision() {
        return this.uploadRevision;
    }

    synchronized boolean unchangedSince(long revision) {
        return !this.dirty && revision == this.uploadRevision;
    }

    public synchronized int getHighWaterMark() {
        return this.highWaterMark;
    }

    public synchronized @Nullable ByteBuffer getMirrorForReadOnly() {
        return this.mirrorView;
    }

    /**
     * Receives the mirror bytes for upload to the backend. Returning {@code false} keeps the mirror dirty, so the next
     * call retries the upload.
     */
    @FunctionalInterface
    public interface Sink {
        boolean accept(ByteBuffer mirror);
    }

    /**
     * Uploads the mirror when it changed since the last successful upload.
     */
    public synchronized boolean syncIfDirty(Sink sink) {
        if (!this.dirty) {
            return false;
        }
        if (this.mirror == null || this.highWaterMark == 0 || this.mirrorView == null) {
            this.uploadRevision++;
            this.dirty = false;
            return false;
        }
        final int activeBytes = this.highWaterMark * BYTES_PER_SECTION;
        this.mirrorView.position(0).limit(activeBytes);
        if (!sink.accept(this.mirrorView)) {
            return false;
        }
        this.uploadRevision++;
        this.dirty = false;
        return true;
    }

    public synchronized void reset() {
        this.uploadRevision++;
        this.mutationRevision++;
        this.mirrorView = null;
        if (this.mirror != null) {
            MemoryUtilities.memFree(this.mirror);
            this.mirror = null;
        }
        this.keyToSlot.clear();
        this.ownedSlots = null;
        this.freeSlots.clear();
        this.capacity = 0;
        this.highWaterMark = 0;
        this.dirty = false;
        this.resetWhenIdle = false;
    }

    public synchronized void shutdown() {
        this.reset();
    }
}
