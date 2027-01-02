package dhj.embeddedt.embeddium.impl.render.chunk.data;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderVisualsService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.util.iterator.ConcatenatedIterator;
import dhj.embeddedt.embeddium.impl.util.iterator.ReversibleObjectArrayIterator;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class MinecraftBuiltRenderSectionData<SPRITE, BLOCKENTITY> extends BuiltRenderSectionData {
    public Collection<SPRITE> animatedSprites = new ObjectOpenHashSet<>();
    public List<BLOCKENTITY> culledBlockEntities = new ObjectArrayList<>();
    public List<BLOCKENTITY> globalBlockEntities = new ObjectArrayList<>();

    @Override
    public void bake() {
        super.bake();
        animatedSprites = List.copyOf(animatedSprites);
        culledBlockEntities = List.copyOf(culledBlockEntities);
        globalBlockEntities = List.copyOf(globalBlockEntities);
    }

    @Override
    public int getVisualBitmaskForSection() {
        int flags = super.getVisualBitmaskForSection();
        if (!animatedSprites.isEmpty()) {
            flags |= (1 << RenderVisualsService.HAS_SPRITES);
        }
        if (!culledBlockEntities.isEmpty() || !globalBlockEntities.isEmpty()) {
            flags |= (1 << RenderVisualsService.HAS_BLOCK_ENTITIES);
        }
        return flags;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        MinecraftBuiltRenderSectionData<?, ?> that = (MinecraftBuiltRenderSectionData<?, ?>) o;
        return Objects.equals(animatedSprites, that.animatedSprites) && Objects.equals(culledBlockEntities, that.culledBlockEntities) && Objects.equals(globalBlockEntities, that.globalBlockEntities);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), animatedSprites, culledBlockEntities, globalBlockEntities);
    }

    public static <BLOCKENTITY> Iterator<BLOCKENTITY> generateBlockEntityIterator(SortedRenderLists renderLists, Collection<RenderSection> globalSections) {
        return generateBlockEntityIterator(renderLists, globalSections, null);
    }

    @SuppressWarnings("unchecked")
    public static <BLOCKENTITY> Iterator<BLOCKENTITY> generateBlockEntityIterator(
            SortedRenderLists renderLists, Collection<RenderSection> globalSections,
            @Nullable Predicate<RenderSection> globalFilter) {
        ObjectArrayList<Iterator<BLOCKENTITY>> iterators = new ObjectArrayList<>();

        Iterator<ChunkRenderList> renderListIterator = renderLists.iterator();

        while (renderListIterator.hasNext()) {
            var renderList = renderListIterator.next();

            var renderSectionIterator = renderList.sectionsWithEntitiesIterator();

            if (renderSectionIterator == null) {
                continue;
            }

            while (renderSectionIterator.hasNext()) {
                var renderSectionId = renderSectionIterator.nextByteAsInt();
                var renderSection = renderList.blockEntitySection(renderSectionId);

                if (renderSection == null) {
                    continue;
                }

                var context = renderSection.getBuiltContext();

                if (context instanceof MinecraftBuiltRenderSectionData<?,?> mcData) {
                    iterators.add((Iterator<BLOCKENTITY>)mcData.culledBlockEntities.iterator());
                }
            }
        }

        for (var renderSection : globalSections) {
            if (globalFilter != null && !globalFilter.test(renderSection)) {
                continue;
            }
            var context = renderSection.getBuiltContext();

            if (context instanceof MinecraftBuiltRenderSectionData<?,?> mcData) {
                iterators.add((Iterator<BLOCKENTITY>)mcData.globalBlockEntities.iterator());
            }
        }

        if(iterators.isEmpty()) {
            return Collections.emptyIterator();
        } else {
            return new ConcatenatedIterator<>(new ReversibleObjectArrayIterator<>(iterators, false));
        }
    }

    public static <BLOCKENTITY> void forEachBlockEntity(Consumer<BLOCKENTITY> consumer, SortedRenderLists renderLists, Collection<RenderSection> globalSections) {
        forEachBlockEntity(consumer, renderLists, globalSections, null);
    }

    @SuppressWarnings("unchecked")
    public static <BLOCKENTITY> void forEachBlockEntity(
            Consumer<BLOCKENTITY> consumer, SortedRenderLists renderLists, Collection<RenderSection> globalSections,
            @Nullable Predicate<RenderSection> globalFilter) {
        Iterator<ChunkRenderList> renderListIterator = renderLists.iterator();

        while (renderListIterator.hasNext()) {
            var renderList = renderListIterator.next();

            var renderSectionIterator = renderList.sectionsWithEntitiesIterator();

            if (renderSectionIterator == null) {
                continue;
            }

            while (renderSectionIterator.hasNext()) {
                var renderSectionId = renderSectionIterator.nextByteAsInt();
                var renderSection = renderList.blockEntitySection(renderSectionId);

                if (renderSection == null) {
                    continue;
                }

                var context = renderSection.getBuiltContext();

                if (context instanceof MinecraftBuiltRenderSectionData<?,?> mcData) {
                    ((List<BLOCKENTITY>)mcData.culledBlockEntities).forEach(consumer);
                }
            }
        }

        for (var renderSection : globalSections) {
            if (globalFilter != null && !globalFilter.test(renderSection)) {
                continue;
            }
            var context = renderSection.getBuiltContext();

            if (context instanceof MinecraftBuiltRenderSectionData<?,?> mcData) {
                ((List<BLOCKENTITY>)mcData.globalBlockEntities).forEach(consumer);
            }
        }
    }
}
