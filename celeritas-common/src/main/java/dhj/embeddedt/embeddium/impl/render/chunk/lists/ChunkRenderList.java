package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.render.chunk.LocalSectionIndex;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.util.iterator.ByteArrayIterator;
import dhj.embeddedt.embeddium.impl.util.iterator.ByteIterator;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.function.Consumer;

public class ChunkRenderList {
    private final RenderRegion region;

    private final boolean captureTerrain;
    private @Nullable TerrainEntries terrainEntries;
    private byte[] selectedFlags;
    private @Nullable long[] selectedGeometryIds;
    private @Nullable ChunkRenderList lastDerived;
    private @Nullable Object selectionIdentity;

    private byte[] sectionsWithGeometry;
    private int sectionsWithGeometryCount = 0;

    private byte[] sectionsWithSprites;
    private int sectionsWithSpritesCount = 0;

    private byte[] sectionsWithEntities;
    private int sectionsWithEntitiesCount = 0;

    private byte[] sectionsNeedingDynamicSort;
    private int sectionsNeedingDynamicSortCount = 0;

    private int size;

    public ChunkRenderList(RenderRegion region) {
        this(region, false);
    }

    ChunkRenderList(RenderRegion region, boolean captureTerrain) {
        this.region = region;
        this.captureTerrain = captureTerrain;
        this.lastDerived = this;
        this.sectionsWithGeometry = new byte[RenderRegion.REGION_SIZE];
        this.sectionsWithSprites = new byte[RenderRegion.REGION_SIZE];
        this.sectionsWithEntities = new byte[RenderRegion.REGION_SIZE];
        this.sectionsNeedingDynamicSort = new byte[RenderRegion.REGION_SIZE];
    }

    private ChunkRenderList(ChunkRenderList source, TerrainEntries terrainEntries) {
        this.region = source.region;
        this.captureTerrain = true;
        this.terrainEntries = terrainEntries;
        this.selectedFlags = new byte[RenderRegion.REGION_SIZE];
        this.selectedGeometryIds = terrainEntries.geometryIds;
        this.sectionsWithGeometry = new byte[derivedCapacity(source.sectionsWithGeometryCount)];
        this.sectionsWithSprites = new byte[derivedCapacity(source.sectionsWithSpritesCount)];
        this.sectionsWithEntities = new byte[derivedCapacity(source.sectionsWithEntitiesCount)];
        this.sectionsNeedingDynamicSort = new byte[derivedCapacity(source.sectionsNeedingDynamicSortCount)];
    }

    private static int derivedCapacity(int count) {
        // append writes at the current count even when the section does not contribute to this array.
        return Math.min(count + 1, RenderRegion.REGION_SIZE);
    }

    /** Captured lists remain read-only while published, including across nested view setup. */
    public void reset() {
        if (this.captureTerrain) {
            throw new IllegalStateException("Cannot reset a captured terrain list");
        }
        this.resetForSearch();
    }

    void resetForSearch() {
        this.lastDerived = this;
        this.selectionIdentity = null;
        if (this.terrainEntries != null) {
            for (int i = 0; i < this.terrainEntries.count; i++) {
                int index = Byte.toUnsignedInt(this.terrainEntries.order[i]);
                this.terrainEntries.sections[index] = null;
            }
            this.terrainEntries.count = 0;
        }
        this.size = 0;
        this.sectionsWithGeometryCount = 0;
        this.sectionsWithSpritesCount = 0;
        this.sectionsWithEntitiesCount = 0;
        this.sectionsNeedingDynamicSortCount = 0;
    }

    public void add(RenderSection render) {
        this.add(render.getSectionIndex(), render.getVisualsServiceFlags());
    }

    /**
     * Adds a section using the metadata captured by the visibility traversal.
     * The collector uses this overload so it does not reread mutable section state after the async search.
     */
    public void add(int sectionIndex, int flags) {
        if (this.captureTerrain) {
            throw new IllegalStateException("Cannot append to a captured terrain list");
        }
        this.append(sectionIndex, flags);
    }

    void capture(int sectionIndex, int flags, RenderSection section, long geometryId) {
        if (!this.captureTerrain || this.terrainEntries != null && this.selectedFlags != this.terrainEntries.flags) {
            throw new IllegalStateException("Only a terrain search can capture section identities");
        }
        var entries = this.terrainEntries;
        if (entries == null) {
            entries = this.terrainEntries = new TerrainEntries();
            this.selectedFlags = entries.flags;
            this.selectedGeometryIds = entries.geometryIds;
        }
        if (entries.count >= RenderRegion.REGION_SIZE) {
            throw new ArrayIndexOutOfBoundsException("Terrain search list is full");
        }
        int entry = entries.count++;
        if (flags != 0) this.append(sectionIndex, flags);
        entries.order[entry] = (byte) sectionIndex;
        entries.flags[sectionIndex] = (byte) flags;
        entries.sections[sectionIndex] = section;
        entries.geometryIds[sectionIndex] = geometryId;
    }

    private void append(int sectionIndex, int flags) {
        if (this.size >= RenderRegion.REGION_SIZE) {
            throw new ArrayIndexOutOfBoundsException("Render list is full");
        }

        this.size++;

        this.sectionsWithGeometry[this.sectionsWithGeometryCount] = (byte) sectionIndex;
        this.sectionsWithGeometryCount += (flags >>> RenderVisualsService.HAS_BLOCK_GEOMETRY) & 1;

        this.sectionsWithSprites[this.sectionsWithSpritesCount] = (byte) sectionIndex;
        this.sectionsWithSpritesCount += (flags >>> RenderVisualsService.HAS_SPRITES) & 1;

        this.sectionsWithEntities[this.sectionsWithEntitiesCount] = (byte) sectionIndex;
        this.sectionsWithEntitiesCount += (flags >>> RenderVisualsService.HAS_BLOCK_ENTITIES) & 1;

        this.sectionsNeedingDynamicSort[this.sectionsNeedingDynamicSortCount] = (byte) sectionIndex;
        this.sectionsNeedingDynamicSortCount += (flags >>> RenderVisualsService.NEEDS_DYNAMIC_SORT) & 1;
    }

    /** Returns the captured section while the region slot and its geometry still match. */
    public @Nullable RenderSection terrainSection(int sectionIndex) {
        var section = this.terrainEntries == null ? null : this.terrainEntries.sections[sectionIndex];
        return section != null && section.getSectionIndex() == sectionIndex && selects(sectionIndex, section, section.terrainGeometryId())
                && section.ownsTerrainSlot() && section.getRegion() == this.region ? section : null;
    }

    /** Checks only the search snapshot. The command owner verifies the live slot with the allocation. */
    public boolean selects(int index, RenderSection section, long geometryId) {
        return this.selectedFlags != null && this.selectedFlags[index] != 0
                && this.terrainEntries.sections[index] == section && this.selectedGeometryIds[index] == geometryId;
    }

    /** A draw can retain the identity of this selection without retaining the pooled search. */
    public Object selectionIdentity() {
        var identity = this.selectionIdentity;
        if (identity == null) identity = this.selectionIdentity = new Object();
        return identity;
    }

    private @Nullable RenderSection ownedTerrainSection(int sectionIndex) {
        var section = this.terrainEntries.sections[sectionIndex];
        return section != null && section.getRegion() == this.region && section.getSectionIndex() == sectionIndex && section.ownsTerrainSlot()
                ? section : null;
    }

    /** Resolves a block entity entry against the section identity used to build this list. */
    public @Nullable RenderSection blockEntitySection(int sectionIndex) {
        return this.captureTerrain ? this.terrainSection(sectionIndex) : this.region.getSection(sectionIndex);
    }

    void visitDynamicSort(TerrainView view, TerrainPipeline pipeline, Consumer<RenderSection> visitor) {
        // A completed upload may have made even an empty search slot sortable since the last traversal.
        var entries = this.terrainEntries;
        if (entries == null) return;
        for (int i = 0; i < entries.count; i++) {
            int index = Byte.toUnsignedInt(entries.order[i]);
            if ((this.region.visualFlags(index) & (1 << RenderVisualsService.NEEDS_DYNAMIC_SORT)) == 0) continue;
            var section = this.ownedTerrainSection(index);
            if (section != null && section.getSortMode() == RenderSection.SortMode.DYNAMIC && pipeline.visible(view, section)) {
                visitor.accept(section);
            }
        }
    }

    void visitSelectedDynamicSort(Consumer<RenderSection> visitor) {
        for (int i = 0; i < this.sectionsNeedingDynamicSortCount; i++) {
            int index = Byte.toUnsignedInt(this.sectionsNeedingDynamicSort[i]);
            var section = this.captureTerrain ? this.terrainSection(index) : this.region.getSection(index);
            if (section != null && section.getSortMode() == RenderSection.SortMode.DYNAMIC) visitor.accept(section);
        }
    }

    @Nullable ChunkRenderList deriveTerrain(TerrainView view, TerrainPipeline pipeline) {
        var entries = this.terrainEntries;
        if (entries == null || entries.count == 0 || !this.region.hasVisualSections()) {
            return this.lastDerived = null;
        }
        var previous = this.lastDerived;
        boolean matchesPrevious = true;
        boolean matchesSearch = previous != this;
        ChunkRenderList derived = null;
        for (int i = 0; i < entries.count; i++) {
            int index = Byte.toUnsignedInt(entries.order[i]);
            int flags = this.region.visualFlags(index);
            var section = flags == 0 ? null : this.ownedTerrainSection(index);
            long geometryId = section == null ? 0 : section.terrainGeometryId();
            int selected = section != null && pipeline.visible(view, section) ? flags : 0;

            if (matchesPrevious || matchesSearch) {
                var prefix = matchesPrevious ? previous : this;
                matchesPrevious = matchesPrevious && matchesEntry(previous, index, selected, geometryId);
                matchesSearch = matchesSearch && matchesEntry(this, index, selected, geometryId);
                if (matchesPrevious || matchesSearch) continue;

                // At least one published selection still matched the entire preceding prefix.
                if (prefix != null) {
                    for (int j = 0; j < i; j++) {
                        int prior = Byte.toUnsignedInt(entries.order[j]);
                        if (prefix.selectedFlags[prior] != 0) {
                            if (derived == null) derived = new ChunkRenderList(this, entries);
                            derived.select(prior, prefix.selectedFlags[prior], prefix.selectedGeometryIds[prior]);
                        }
                    }
                }
            }
            if (selected != 0) {
                if (derived == null) derived = new ChunkRenderList(this, entries);
                derived.select(index, selected, geometryId);
            }
        }
        var result = matchesPrevious ? previous : matchesSearch ? this : derived;
        return this.lastDerived = result == null || result.size == 0 ? null : result;
    }

    private static boolean matchesEntry(@Nullable ChunkRenderList selection, int index, int flags, long geometryId) {
        if (selection == null) return flags == 0;
        return selection.selectedFlags[index] == flags && (flags == 0 || selection.selectedGeometryIds[index] == geometryId);
    }

    private void select(int index, int flags, long geometryId) {
        this.sectionsWithGeometry = growDerived(this.sectionsWithGeometry, this.sectionsWithGeometryCount);
        this.sectionsWithSprites = growDerived(this.sectionsWithSprites, this.sectionsWithSpritesCount);
        this.sectionsWithEntities = growDerived(this.sectionsWithEntities, this.sectionsWithEntitiesCount);
        this.sectionsNeedingDynamicSort = growDerived(this.sectionsNeedingDynamicSort, this.sectionsNeedingDynamicSortCount);
        this.append(index, flags);
        this.selectedFlags[index] = (byte) flags;
        if (geometryId != this.terrainEntries.geometryIds[index]) {
            if (this.selectedGeometryIds == this.terrainEntries.geometryIds) this.selectedGeometryIds = this.terrainEntries.geometryIds.clone();
            this.selectedGeometryIds[index] = geometryId;
        }
    }

    private static byte[] growDerived(byte[] sections, int count) {
        return count < sections.length ? sections
                : Arrays.copyOf(sections, Math.min(sections.length * 2, RenderRegion.REGION_SIZE));
    }

    private static final class TerrainEntries {
        private int count;
        private final byte[] order = new byte[RenderRegion.REGION_SIZE];
        private final byte[] flags = new byte[RenderRegion.REGION_SIZE];
        private final RenderSection[] sections = new RenderSection[RenderRegion.REGION_SIZE];
        private final long[] geometryIds = new long[RenderRegion.REGION_SIZE];
    }

    /** Native lists expose their backing array. Captured searches and their derived views retain exclusive ownership. */
    public byte[] getSectionsWithGeometry() {
        return this.captureTerrain ? copyGeometry() : this.sectionsWithGeometry;
    }

    /** Read one unsigned slot without allocating an array in the draw loop. */
    public final int geometrySectionIndex(int cursor) {
        return Byte.toUnsignedInt(this.sectionsWithGeometry[cursor]);
    }

    /** A cached batch keeps the exact section order independently of the search pool. */
    public byte[] copyGeometry() {
        return Arrays.copyOf(this.sectionsWithGeometry, this.sectionsWithGeometryCount);
    }

    /** Compare a cached batch without handing its caller the mutable search array. */
    public boolean matchesGeometry(byte[] snapshot) {
        return snapshot.length == this.sectionsWithGeometryCount
            && Arrays.equals(snapshot, 0, snapshot.length, this.sectionsWithGeometry, 0, snapshot.length);
    }

    /**
     * Returns a forward iterator over the local section indices whose translucent geometry has to be resorted as
     * the camera crosses a cut plane, or null when none of them do.
     */
    public @Nullable ByteIterator sectionsNeedingDynamicSortIterator() {
        if (this.sectionsNeedingDynamicSortCount == 0) {
            return null;
        }

        return new ByteArrayIterator(this.sectionsNeedingDynamicSort, this.sectionsNeedingDynamicSortCount);
    }

    /**
     * Returns a forward iterator over local section indices with geometry.
     */
    public @Nullable ByteIterator sectionsWithGeometryIterator() {
        if (this.sectionsWithGeometryCount == 0) {
            return null;
        }

        return new ByteArrayIterator(this.sectionsWithGeometry, this.sectionsWithGeometryCount);
    }

    public @Nullable ByteIterator sectionsWithSpritesIterator() {
        if (this.sectionsWithSpritesCount == 0) {
            return null;
        }

        return new ByteArrayIterator(this.sectionsWithSprites, this.sectionsWithSpritesCount);
    }

    public @Nullable ByteIterator sectionsWithEntitiesIterator() {
        if (this.sectionsWithEntitiesCount == 0) {
            return null;
        }

        return new ByteArrayIterator(this.sectionsWithEntities, this.sectionsWithEntitiesCount);
    }

    public int getSectionsWithGeometryCount() {
        return this.sectionsWithGeometryCount;
    }

    public int getSectionsWithSpritesCount() {
        return this.sectionsWithSpritesCount;
    }

    /** Resolve a visible sprite source without allocating a per-region iterator on each camera update. */
    public @Nullable RenderSection terrainSpriteSection(int cursor) {
        return terrainSection(Byte.toUnsignedInt(this.sectionsWithSprites[cursor]));
    }

    public int getSectionsWithEntitiesCount() {
        return this.sectionsWithEntitiesCount;
    }

    public RenderRegion getRegion() {
        return this.region;
    }

    public int size() {
        return this.size;
    }

    @Override
    public String toString() {
        var iterator = this.sectionsWithGeometryIterator();
        if (iterator == null) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        int originX = this.region.getChunkX();
        int originY = this.region.getChunkY();
        int originZ = this.region.getChunkZ();
        while (iterator.hasNext()) {
            int sectionIndex = iterator.nextByteAsInt();
            int chunkX = originX + LocalSectionIndex.unpackX(sectionIndex);
            int chunkY = originY + LocalSectionIndex.unpackY(sectionIndex);
            int chunkZ = originZ + LocalSectionIndex.unpackZ(sectionIndex);
            sb.append("(").append(chunkX).append(", ").append(chunkY).append(", ").append(chunkZ).append(")");
            if (iterator.hasNext()) {
                sb.append(", ");
            }
        }
        sb.append("]");
        return sb.toString();
    }
}
