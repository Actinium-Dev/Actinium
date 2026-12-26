package com.dhj.actinium.world.cloned;

import com.dhj.actinium.world.WorldHeight;
import com.dhj.actinium.world.WorldSlice;
import dhj.embeddedt.embeddium.impl.util.PositionUtil;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import it.unimi.dsi.fastutil.longs.Long2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.TimeUnit;

/**
 * Owns the {@link ClonedChunkSection} snapshots of one world: an LRU cache by section position, the
 * reference counts of the tasks using them, and a free queue of sections that are no longer cached
 * so their storage can be reused by the next position.
 *
 * <p>Ownership: {@link #acquire(int, int, int)} returns a section with one reference added, and the
 * caller must release it through {@link #release(ClonedChunkSection[])} once the consuming slice or
 * task is done. {@link #invalidate(int, int, int)} drops a position from the cache; a section that a
 * task still holds is only parked in the free queue after that task releases it.
 */
public class ClonedChunkSectionCache {
    private static final int MAX_CACHE_SIZE = 2048; /* number of entries */
    private static final long MAX_CACHE_DURATION = TimeUnit.SECONDS.toNanos(5); /* number of nanoseconds */
    private static final int MAX_FREE = 64; /* number of recycled sections kept for reuse */

    private final World world;
    private final WorldHeight height;

    private final Long2ReferenceLinkedOpenHashMap<ClonedChunkSection> positionToEntry = new Long2ReferenceLinkedOpenHashMap<>();

    /** The LRU lock may nest this lock. Workers only take this lock and never wait for world reads. */
    private final ObjectList<ClonedChunkSection> free = new ObjectArrayList<>();

    private long time; // updated once per frame to be the elapsed time since application start

    public ClonedChunkSectionCache(World world, WorldHeight height) {
        this.world = world;
        this.height = height;
        this.time = getMonotonicTimeSource();
    }

    public WorldHeight worldHeight() {
        return this.height;
    }

    public synchronized void cleanup() {
        this.time = getMonotonicTimeSource();

        while (!this.positionToEntry.isEmpty()) {
            ClonedChunkSection oldest = this.positionToEntry.get(this.positionToEntry.firstLongKey());

            if (oldest == null || this.time <= oldest.getLastUsedTimestamp() + MAX_CACHE_DURATION) {
                break;
            }

            evict(this.positionToEntry.removeFirst());
        }
    }

    @NotNull
    public synchronized ClonedChunkSection acquire(int x, int y, int z) {
        return acquire(x, y, z, null);
    }

    /** Fill a single snapshot in column order. The caller releases all filled slots even after a partial failure. */
    public synchronized void acquireSlice(SectionPos origin, ClonedChunkSection[] sections) {
        int radius = WorldSlice.NEIGHBOR_CHUNK_RADIUS;
        int last = radius * 2;
        if (WorldSlice.getLocalSectionIndex(last, last, last) >= sections.length) {
            throw new IllegalArgumentException("The section table cannot hold a full world slice");
        }
        var biomes = new ClonedChunkSection.ColumnBiomes();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    int slot = WorldSlice.getLocalSectionIndex(dx + radius, dy + radius, dz + radius);
                    sections[slot] = acquire(origin.x() + dx, origin.y() + dy, origin.z() + dz, biomes);
                }
            }
        }
    }

    /** A cache hit must not supply an earlier snapshot's biome table to a new section. */
    private @NotNull ClonedChunkSection acquire(int x, int y, int z, @Nullable ClonedChunkSection.ColumnBiomes biomes) {
        long pos = PositionUtil.packSection(x, y, z);
        ClonedChunkSection section = this.positionToEntry.getAndMoveToLast(pos);
        // The packed key has 20 Y bits. A teleport can reuse a previous window's key.
        if (section != null && section.getPosition().y() != y) {
            evict(this.positionToEntry.remove(pos));
            section = null;
        }

        if (section == null) {
            while (this.positionToEntry.size() >= MAX_CACHE_SIZE) {
                evict(this.positionToEntry.removeFirst());
            }

            section = this.createSection(pos, x, y, z, biomes);
        }

        synchronized (this.free) {
            section.refs++;
        }
        section.setLastUsedTimestamp(this.time);

        return section;
    }

    @NotNull
    private ClonedChunkSection createSection(long key, int x, int y, int z,
                                            @Nullable ClonedChunkSection.ColumnBiomes biomes) {
        ClonedChunkSection section;
        synchronized (this.free) {
            section = this.free.isEmpty() ? null : this.free.remove(this.free.size() - 1);
        }

        if (section == null) {
            section = new ClonedChunkSection(this.world);
        }

        section.initForSlice(new SectionPos(x, y, z), this.height, biomes);
        section.cached = true;
        this.positionToEntry.putAndMoveToLast(key, section);

        return section;
    }

    public synchronized void invalidate(int x, int y, int z) {
        long key = PositionUtil.packSection(x, y, z);
        var section = this.positionToEntry.get(key);
        if (section != null && section.getPosition().y() == y) {
            this.positionToEntry.remove(key);
            evict(section);
        }
    }

    /**
     * Releases one reference per section of {@code sections}. Null entries are skipped so a partially
     * filled snapshot array can be released as-is.
     *
     * @throws IllegalStateException when a section is released more often than it was acquired
     */
    public void release(ClonedChunkSection[] sections) {
        synchronized (this.free) {
            for (ClonedChunkSection section : sections) {
                if (section == null) continue;
                if (section.refs == 0) {
                    throw new IllegalStateException("Released a ClonedChunkSection more often than acquired: "
                            + section.getPosition());
                }
                section.refs--;
                recycleIfIdle(section);
            }
        }
    }

    private void evict(ClonedChunkSection section) {
        synchronized (this.free) {
            section.cached = false;
            recycleIfIdle(section);
        }
    }

    private void recycleIfIdle(ClonedChunkSection section) {
        if (!section.cached && section.refs == 0 && this.free.size() < MAX_FREE) {
            section.reset();
            this.free.add(section);
        }
    }

    private static long getMonotonicTimeSource() {
        return System.nanoTime();
    }
}
