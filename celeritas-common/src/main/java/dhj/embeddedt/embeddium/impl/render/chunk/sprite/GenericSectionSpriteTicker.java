package dhj.embeddedt.embeddium.impl.render.chunk.sprite;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionTicker;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

public class GenericSectionSpriteTicker<T> implements SectionTicker {
    private static final Object[] NO_SPRITES = new Object[0];

    private static final int PRUNE_INTERVAL = 1024;

    private volatile ReferenceOpenHashSet<T> sprites = new ReferenceOpenHashSet<>();

    private final Consumer<T> markActive;

    private final Reference2ObjectOpenHashMap<RenderRegion, CachedRegionSprites> regionCache = new Reference2ObjectOpenHashMap<>();

    // Scratch set for deduplicating a region's sprites while recomputing its cache entry
    private final ReferenceOpenHashSet<Object> scratch = new ReferenceOpenHashSet<>();
    private final long[] selected = new long[(RenderRegion.REGION_SIZE + Long.SIZE - 1) / Long.SIZE];

    private int searchIndex;

    private static final class CachedRegionSprites {
        int revision;
        long[] selection;
        Object[] sprites;
        int lastSeenSearch;
    }

    public GenericSectionSpriteTicker(Consumer<T> markActive) {
        this.markActive = markActive;
    }

    @Override
    public void tickVisibleRenders() {
        this.sprites.forEach(this.markActive);
    }

    @Override
    public String getDebugString() {
        return "A: " + this.sprites.size();
    }

    /** Filtered lists and sprite replay share the render thread, so the set can be reused between views. */
    @Override
    @SuppressWarnings("unchecked")
    public void onTerrainListUpdated(List<ChunkRenderList> renderLists) {
        var visible = this.sprites;
        visible.clear();
        int search = ++this.searchIndex;
        for (int i = 0, size = renderLists.size(); i < size; i++) {
            var list = renderLists.get(i);
            int count = list.getSectionsWithSpritesCount();
            if (count == 0) continue;
            var region = list.getRegion();
            var cached = regionCache.get(region);
            if (cached == null) {
                cached = new CachedRegionSprites();
                regionCache.put(region, cached);
            }
            // Nested views can select different slots within the same unchanged region.
            Arrays.fill(selected, 0);
            for (int j = 0; j < count; j++) {
                var section = list.terrainSpriteSection(j);
                if (section != null) {
                    int index = section.getSectionIndex();
                    selected[index >>> 6] |= 1L << index;
                }
            }
            if (cached.revision != region.getDataRevision() || !Arrays.equals(selected, cached.selection)) {
                this.recomputeSelected(region, cached);
            }
            cached.lastSeenSearch = search;
            for (Object sprite : cached.sprites) visible.add((T) sprite);
        }
        if (search % PRUNE_INTERVAL == 0) {
            this.regionCache.values().removeIf(entry -> search - entry.lastSeenSearch > PRUNE_INTERVAL);
        }
    }

    private void recomputeSelected(RenderRegion region, CachedRegionSprites cached) {
        for (int i = 0; i < selected.length; i++) {
            for (long bits = selected[i]; bits != 0; bits &= bits - 1) {
                var section = region.getSection((i << 6) + Long.numberOfTrailingZeros(bits));
                if (!(section.getBuiltContext() instanceof MinecraftBuiltRenderSectionData<?, ?> data)) continue;
                if (data.animatedSprites instanceof List<?> sprites) {
                    for (int k = 0, count = sprites.size(); k < count; k++) scratch.add(sprites.get(k));
                } else {
                    scratch.addAll(data.animatedSprites);
                }
            }
        }
        if (cached.selection == null) cached.selection = selected.clone();
        else System.arraycopy(selected, 0, cached.selection, 0, selected.length);
        this.finishRegion(region, cached);
    }

    @Override
    public void onRenderListUpdated(List<ChunkRenderList> renderLists) {
        var spriteSet = new ReferenceOpenHashSet<T>(this.sprites.size());
        int search = ++this.searchIndex;

        //noinspection ForLoopReplaceableByForEach
        for (int i = 0; i < renderLists.size(); i++) {
            ChunkRenderList renderList = renderLists.get(i);

            if (renderList.getSectionsWithSpritesCount() == 0) {
                continue;
            }

            var region = renderList.getRegion();
            var cached = this.regionCache.get(region);

            if (cached == null) {
                cached = new CachedRegionSprites();
                cached.revision = region.getDataRevision() - 1;
                this.regionCache.put(region, cached);
            }

            if (cached.selection != null || cached.revision != region.getDataRevision()) {
                cached.selection = null;
                this.recompute(region, cached);
            }

            cached.lastSeenSearch = search;

            var regionSprites = cached.sprites;
            //noinspection ForLoopReplaceableByForEach
            for (int j = 0; j < regionSprites.length; j++) {
                //noinspection unchecked
                spriteSet.add((T) regionSprites[j]);
            }
        }

        if ((search % PRUNE_INTERVAL) == 0) {
            this.regionCache.values().removeIf(entry -> search - entry.lastSeenSearch > PRUNE_INTERVAL);
        }

        this.sprites = spriteSet;
    }

    private void recompute(RenderRegion region, CachedRegionSprites cached) {
        var scratch = this.scratch;

        for (int sectionIndex = 0; sectionIndex < RenderRegion.REGION_SIZE; sectionIndex++) {
            var section = region.getSection(sectionIndex);

            if (section == null) {
                continue;
            }

            if (!(section.getBuiltContext() instanceof MinecraftBuiltRenderSectionData<?, ?> mcData)) {
                continue;
            }

            var sprites = mcData.animatedSprites;

            if (!sprites.isEmpty()) {
                scratch.addAll(sprites);
            }
        }

        this.finishRegion(region, cached);
    }

    private void finishRegion(RenderRegion region, CachedRegionSprites cached) {
        cached.revision = region.getDataRevision();
        cached.sprites = scratch.isEmpty() ? NO_SPRITES : scratch.toArray();
        scratch.clear();
    }
}
