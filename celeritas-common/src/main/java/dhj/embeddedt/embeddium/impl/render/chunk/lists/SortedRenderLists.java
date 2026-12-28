package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.util.iterator.ReversibleObjectArrayIterator;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Set;

public class SortedRenderLists implements ChunkRenderListIterable {
    private static final SortedRenderLists EMPTY = new SortedRenderLists(new ObjectArrayList<>());

    private final ObjectArrayList<ChunkRenderList> lists;
    private final Set<TerrainRenderPass> passes;
    private final boolean capturedTerrain;
    private final @Nullable RenderListManager terrainOwner;
    private final @Nullable TerrainView terrainView;
    private final @Nullable TerrainPipeline terrainPipeline;
    private final long terrainEpoch;

    SortedRenderLists(ObjectArrayList<ChunkRenderList> lists) {
        this(lists, false);
    }

    SortedRenderLists(ObjectArrayList<ChunkRenderList> lists, boolean captureTerrain) {
        this(lists, getAllPassesInLists(lists, captureTerrain), captureTerrain, null, null, null, 0);
    }

    private SortedRenderLists(ObjectArrayList<ChunkRenderList> lists, Set<TerrainRenderPass> passes,
                              boolean capturedTerrain,
                              @Nullable RenderListManager terrainOwner, @Nullable TerrainView terrainView,
                              @Nullable TerrainPipeline terrainPipeline, long terrainEpoch) {
        this.lists = lists;
        this.passes = passes;
        this.capturedTerrain = capturedTerrain;
        this.terrainOwner = terrainOwner;
        this.terrainView = terrainView;
        this.terrainPipeline = terrainPipeline;
        this.terrainEpoch = terrainEpoch;
    }

    private static Set<TerrainRenderPass> getAllPassesInLists(ObjectArrayList<ChunkRenderList> lists, boolean captureTerrain) {
        ReferenceOpenHashSet<TerrainRenderPass> usedPasses = new ReferenceOpenHashSet<>();

        final var listCount = lists.size();
        final Object[] listArray = lists.elements();
        for (int i = 0; i < listCount; i++) {
            ChunkRenderList list = (ChunkRenderList) listArray[i];
            usedPasses.addAll(list.getRegion().getPasses());
        }

        return captureTerrain ? Collections.unmodifiableSet(usedPasses) : usedPasses;
    }

    SortedRenderLists deriveTerrain(RenderListManager owner, TerrainView view, TerrainPipeline pipeline, long epoch) {
        ObjectArrayList<ChunkRenderList> derived = null;
        for (int i = 0; i < this.lists.size(); i++) {
            var original = this.lists.get(i);
            var list = original.deriveTerrain(view, pipeline);
            if (derived == null) {
                if (list == original) continue;
                derived = new ObjectArrayList<>(this.lists.size());
                for (int j = 0; j < i; j++) derived.add(this.lists.get(j));
            }
            if (list != null) derived.add(list);
        }
        var current = derived == null ? this.lists : derived;
        return new SortedRenderLists(current, getAllPassesInLists(current, true),
                this.capturedTerrain, owner, view, pipeline, epoch);
    }

    List<ChunkRenderList> lists() {
        return Collections.unmodifiableList(this.lists);
    }

    /** Camera identity used to derive this list, or null for a native list. */
    public @Nullable TerrainView terrainView() {
        return this.terrainView;
    }

    /** Extension owning this derivation, or null for a native list. */
    public @Nullable TerrainPipeline terrainPipeline() {
        return this.terrainPipeline;
    }

    /** Checks whether the renderer still publishes this derivation and the policy epoch still matches. */
    public boolean terrainCurrent() {
        return this.terrainOwner == null || this.terrainOwner.isCurrentTerrainLists(this, this.terrainEpoch);
    }

    @Override
    public int getNumRegions() {
        return this.lists.size();
    }

    @Override
    public ChunkRenderList getRegion(int index) {
        return this.lists.get(index);
    }

    @Override
    public ReversibleObjectArrayIterator<ChunkRenderList> iterator(boolean reverse) {
        return new ReversibleObjectArrayIterator<>(this.lists, reverse);
    }

    @Override
    public boolean hasPass(TerrainRenderPass pass) {
        return this.passes.contains(pass);
    }

    public Set<TerrainRenderPass> getPasses() {
        return this.passes;
    }

    public static SortedRenderLists empty() {
        return EMPTY;
    }
}
