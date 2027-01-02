package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice.SectionRange;
import dhj.embeddedt.embeddium.impl.util.PositionUtil;
import it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.jetbrains.annotations.Nullable;

/** Keeps ready chunk columns attached only over the searchable part of a tall world. */
final class SectionColumns {
    /** Applies section lifecycle events through the renderer's normal resource handling. */
    @FunctionalInterface
    interface Change {
        /** Adds or removes one section at its world coordinates. */
        void apply(int x, int y, int z);
    }

    private final Change add;
    private final Change remove;
    private @Nullable LongOpenHashSet columns;
    // Off-thread rebuild notifications need a consistent pair of bounds.
    private volatile SectionRange range;
    private @Nullable SavedRange saved;
    private @Nullable Int2IntLinkedOpenHashMap nestedHeights;

    private record SavedRange(SectionRange range, @Nullable SavedRange previous) {}

    SectionColumns(int minY, int maxY, int renderDistance, Change add, Change remove) {
        this.add = add;
        this.remove = remove;
        if (SectionLattice.fitsWorld(renderDistance, minY, maxY)) {
            this.range = new SectionRange(minY, maxY);
        } else {
            this.columns = new LongOpenHashSet();
            this.range = new SectionRange(minY, minY);
        }
    }

    SectionRange range() {
        return this.range;
    }

    void load(int x, int z) {
        if (this.columns != null && !this.columns.add(PositionUtil.packChunk(x, z))) return;
        applyColumn(this.add, x, z);
    }

    void unload(int x, int z) {
        if (this.columns != null && !this.columns.remove(PositionUtil.packChunk(x, z))) return;
        applyColumn(this.remove, x, z);
    }

    private void applyColumn(Change change, int x, int z) {
        if (nestedHeights == null) {
            apply(change, x, z, this.range.min(), this.range.maxExclusive());
        } else {
            for (var heights = nestedHeights.values().iterator(); heights.hasNext();) {
                change.apply(x, heights.nextInt(), z);
            }
        }
    }

    /** A nested search may move the vertical window while the enclosing draw still holds its sections. */
    TerrainScope saveRange() {
        var parent = this.saved = new SavedRange(this.range, this.saved);
        return () -> {
            if (this.saved != parent) throw new IllegalStateException("Terrain windows must be restored in reverse order");
            this.saved = parent.previous();
            if (nestedHeights != null) moveNested(parent.range());
        };
    }

    void move(SectionRange next, Iterable<RenderSection> attached) {
        SectionRange previous = this.range;
        if (previous.equals(next)) return;
        if (this.columns == null) {
            // Widely separated cameras can exhaust the slot budget even when one camera fits.
            this.columns = new LongOpenHashSet();
            for (RenderSection section : attached) {
                this.columns.add(PositionUtil.packChunk(section.getChunkX(), section.getChunkZ()));
            }
        }
        if (this.saved != null) {
            moveNested(next);
            return;
        }
        this.applyDifference(this.remove, previous, next);
        this.applyDifference(this.add, next, previous);
        this.range = next;
    }

    /** Retain the union of the active bands, without attaching the gap between distant cameras. */
    private void moveNested(SectionRange next) {
        var previous = nestedHeights == null ? heights(this.range) : nestedHeights;
        var requested = heights(next);
        for (SavedRange parent = saved; parent != null; parent = parent.previous()) {
            addHeights(requested, parent.range());
        }
        applyHeightDifference(remove, previous, requested);
        applyHeightDifference(add, requested, previous);
        this.nestedHeights = saved == null ? null : requested;
        this.range = next;
    }

    private static Int2IntLinkedOpenHashMap heights(SectionRange range) {
        var heights = new Int2IntLinkedOpenHashMap();
        addHeights(heights, range);
        return heights;
    }

    private static void addHeights(Int2IntLinkedOpenHashMap heights, SectionRange range) {
        // Packed section keys have a limited Y field. The active camera wins an alias until its scope closes.
        for (int y = range.min(); y < range.maxExclusive(); y++) {
            heights.putIfAbsent((int) PositionUtil.packSection(0, y, 0), y);
        }
    }

    private void applyHeightDifference(Change change, Int2IntLinkedOpenHashMap source, Int2IntLinkedOpenHashMap other) {
        for (var it = source.int2IntEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            int key = entry.getIntKey();
            int y = entry.getIntValue();
            if (other.containsKey(key) && other.get(key) == y) continue;
            for (var iterator = columns.iterator(); iterator.hasNext();) {
                long column = iterator.nextLong();
                change.apply(PositionUtil.unpackChunkX(column), y, PositionUtil.unpackChunkZ(column));
            }
        }
    }

    private void applyDifference(Change change, SectionRange source, SectionRange excluded) {
        if (source.min() == source.maxExclusive()
                || source.min() >= excluded.min() && source.maxExclusive() <= excluded.maxExclusive()) return;
        int bottomEnd = Math.min(source.maxExclusive(), excluded.min());
        int topStart = Math.max(source.min(), excluded.maxExclusive());
        for (var iterator = this.columns.iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            int x = PositionUtil.unpackChunkX(key);
            int z = PositionUtil.unpackChunkZ(key);
            apply(change, x, z, source.min(), bottomEnd);
            apply(change, x, z, topStart, source.maxExclusive());
        }
    }

    private static void apply(Change change, int x, int z, int minY, int maxY) {
        for (int y = minY; y < maxY; y++) change.apply(x, y, z);
    }
}
