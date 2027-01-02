package dhj.embeddedt.embeddium.impl.render.chunk;

import org.jetbrains.annotations.Nullable;

/** Per-owner state. Workers read the published identities, never the region's mutable slot table. */
final class TerrainSection {
    volatile @Nullable Object data;
    volatile boolean waiting;
    volatile boolean deferred;
    volatile boolean retired;
    volatile long geometryId;
    volatile long build;
    volatile long sort;
    long revision;
    long dispatch;

    /** Render-thread check of the actual slot and the absolute coordinates encoded by the region. */
    static boolean owns(RenderSection section) {
        var region = section.getRegion();
        int slot = section.getSectionIndex();
        return !section.isDisposed() && region.getSection(slot) == section
            && section.getChunkX() == region.getChunkX() + LocalSectionIndex.unpackX(slot)
            && section.getChunkY() == region.getChunkY() + LocalSectionIndex.unpackY(slot)
            && section.getChunkZ() == region.getChunkZ() + LocalSectionIndex.unpackZ(slot);
    }
}
