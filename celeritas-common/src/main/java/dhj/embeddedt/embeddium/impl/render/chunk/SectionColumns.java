package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice.SectionRange;
import dhj.embeddedt.embeddium.impl.util.PositionUtil;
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
        apply(this.add, x, z, this.range.min(), this.range.maxExclusive());
    }

    void unload(int x, int z) {
        if (this.columns != null && !this.columns.remove(PositionUtil.packChunk(x, z))) return;
        apply(this.remove, x, z, this.range.min(), this.range.maxExclusive());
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
        this.applyDifference(this.remove, previous, next);
        this.applyDifference(this.add, next, previous);
        this.range = next;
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
