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
    private @Nullable Object drawIdentity;
    private @Nullable TerrainDerivation lastDerived;

    SortedRenderLists(ObjectArrayList<ChunkRenderList> lists) {
        this(lists, false);
    }

    SortedRenderLists(ObjectArrayList<ChunkRenderList> lists, boolean captureTerrain) {
        this(lists, captureTerrain ? new int[lists.size()] : null);
    }

    private SortedRenderLists(ObjectArrayList<ChunkRenderList> lists, int @Nullable [] revisions) {
        this(lists, collectPasses(lists, revisions), revisions != null, null, null, null, 0);
        if (revisions != null) this.lastDerived = new TerrainDerivation(lists, this.passes, revisions);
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

    private static Set<TerrainRenderPass> collectPasses(ObjectArrayList<ChunkRenderList> lists, int @Nullable [] revisions) {
        ReferenceOpenHashSet<TerrainRenderPass> usedPasses = new ReferenceOpenHashSet<>();

        final var listCount = lists.size();
        final Object[] listArray = lists.elements();
        for (int i = 0; i < listCount; i++) {
            var region = ((ChunkRenderList) listArray[i]).getRegion();
            if (revisions != null) revisions[i] = region.getPassSetUpdateCount();
            region.collectPasses(usedPasses);
        }

        return revisions != null ? Collections.unmodifiableSet(usedPasses) : usedPasses;
    }

    SortedRenderLists deriveTerrain(RenderListManager owner, TerrainView view, TerrainPipeline pipeline, long epoch) {
        if (this == EMPTY) {
            return new SortedRenderLists(lists, Collections.emptySet(), false, owner, view, pipeline, epoch);
        }
        var previous = this.lastDerived;
        var previousLists = previous == null ? this.lists : previous.lists;
        final Object[] previousRegions = previousLists.elements();
        final int previousCount = previousLists.size();
        ObjectArrayList<ChunkRenderList> derived = null;
        final int count = this.lists.size();
        final Object[] regions = this.lists.elements();
        int selected = 0;
        for (int i = 0; i < count; i++) {
            var original = (ChunkRenderList) regions[i];
            var list = original.deriveTerrain(view, pipeline);
            if (list == null) continue;
            if (derived == null) {
                if (selected < previousCount && list == previousRegions[selected]) {
                    selected++;
                    continue;
                }
                derived = copyPrefix(previousRegions, selected, count);
            }
            derived.add(list);
            selected++;
        }
        if (derived == null && selected != previousCount) {
            derived = copyPrefix(previousRegions, selected, selected);
        }
        var current = derived == null ? previousLists : derived;
        // Visibility callbacks may change earlier regions. Recheck pass revisions only after the last callback.
        if (previous == null || !previous.passesCurrent(current)) {
            int[] passRevisions = new int[current.size()];
            previous = new TerrainDerivation(current, collectPasses(current, passRevisions), passRevisions);
        } else if (current != previous.lists) {
            previous = new TerrainDerivation(current, previous.passes, previous.passRevisions);
        }
        this.lastDerived = previous;
        return new SortedRenderLists(current, previous.passes,
                this.capturedTerrain, owner, view, pipeline, epoch);
    }

    private static ObjectArrayList<ChunkRenderList> copyPrefix(Object[] regions, int count, int capacity) {
        var lists = new ObjectArrayList<ChunkRenderList>(capacity);
        for (int i = 0; i < count; i++) lists.add((ChunkRenderList) regions[i]);
        return lists;
    }

    private record TerrainDerivation(ObjectArrayList<ChunkRenderList> lists, Set<TerrainRenderPass> passes,
                                     int[] passRevisions) {
        private boolean passesCurrent(ObjectArrayList<ChunkRenderList> current) {
            if (current.size() != passRevisions.length) return false;
            final Object[] regions = lists.elements();
            final Object[] selected = current.elements();
            for (int i = 0; i < passRevisions.length; i++) {
                var region = ((ChunkRenderList) regions[i]).getRegion();
                if (current != lists && ((ChunkRenderList) selected[i]).getRegion() != region) return false;
                // Only managed regions publish a read-only pass set with versioned changes.
                if (region.terrainRetirement() == null || region.getPassSetUpdateCount() != passRevisions[i]) return false;
            }
            return true;
        }
    }

    SortedRenderLists forView(TerrainView view) {
        return new SortedRenderLists(lists, passes, capturedTerrain, terrainOwner, view, terrainPipeline, terrainEpoch);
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

    /** Identifies a specific view publication without retaining any camera or search references. */
    public synchronized @Nullable Object drawIdentity() {
        if (this.terrainView == null) return null;
        if (this.drawIdentity == null) this.drawIdentity = new Object();
        return this.drawIdentity;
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
