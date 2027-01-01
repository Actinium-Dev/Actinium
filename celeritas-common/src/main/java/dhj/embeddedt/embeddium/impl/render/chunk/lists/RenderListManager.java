package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import lombok.Getter;
import lombok.Setter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;
import org.joml.Vector3ic;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Owns the render lists of one pass (terrain, or the shadow pass) and the search that produces them. The lattice
 * and search thread are shared between passes through {@link SectionGraph}.
 */
public class RenderListManager {
    private static final ProfilePoint OCCLUSION_SEARCH = new ProfilePoint("chunk.occlusionSearch");
    private static final TerrainScope NO_TERRAIN_SCOPE = () -> {};

    private SortedRenderLists renderLists;
    @Getter
    @NotNull
    private ChunkRebuildLists rebuildLists;
    /** Changes whenever the current queues are replaced, including entry to and exit from a nested view. */
    @Getter
    private long rebuildGeneration;

    private @Nullable TerrainPipeline terrainPipeline;
    private @Nullable TerrainView terrainView;
    private @Nullable SortedRenderLists terrainLists;
    private @Nullable SortedRenderLists tickedTerrainLists;
    private @Nullable RenderListPool.Slot publishedSlot;
    private @Nullable RenderListPool.Slot pendingSlot;
    private long terrainListsEpoch;
    private long terrainInvalidation;

    private final SectionGraph graph;
    private final SectionLattice lattice;
    // Render list containers rotate between two slots; see RenderListPool.
    private final RenderListPool renderListPool = new RenderListPool();
    // Whether this manager produces the shadow pass's lists. The shadow search is orthographic and receiver-driven;
    // the terrain search is the camera-rooted one with the angular frustum clamp.
    private final boolean shadow;
    // Whether this pass's searches run on the shared search thread rather than inline.
    private final boolean async;

    // Non-null for the duration of an in-progress graph search (already completed when the search ran inline).
    private CompletableFuture<VisibleChunkCollector> currentOcclusionFuture;

    @Getter
    @Setter
    private boolean needsUpdate = true;

    @Getter
    private int lastUpdatedFrame;

    private int pendingLastUpdatedFrame;
    private boolean submittedTerrainFrustumBypass;
    private boolean publishedTerrainFrustumBypass;

    @NotNull
    private SectionLattice.VisibilitySnapshot visibilitySnapshot = SectionLattice.VisibilitySnapshot.EMPTY;

    // Snapshot produced by the in-progress search. Written on the async thread; read on the render thread
    // in finishPreviousGraphUpdate() after join() establishes happens-before, then published to visibilitySnapshot.
    @Nullable
    private SectionLattice.VisibilitySnapshot pendingVisibilitySnapshot;

    @Nullable
    private final SectionTicker sectionTicker;

    public record RenderListDebugStatistics(Object2IntOpenHashMap<TerrainRenderPass> renderPassCounts, int[] sortingSectionCounts) {
        public String getSortingString() {
            StringBuilder sb = new StringBuilder();

            sb.append("Sorting: ");
            String[] names = SortState.DEBUG_NAMES;
            for (int i = 0; i < names.length; i++) {
                sb.append(names[i]);
                sb.append('=');
                sb.append(sortingSectionCounts[i]);
                if((i + 1) < names.length) {
                    sb.append(", ");
                }
            }

            return sb.toString();
        }
    }

    private RenderListDebugStatistics debugStatistics;

    /**
     * @param graph  the lattice and search thread shared with the other pass's manager
     * @param mode   which passes search asynchronously: {@code EVERYTHING} for both, {@code ONLY_SHADOW} for the
     *               shadow pass alone, {@code NONE} for neither
     */
    public RenderListManager(SectionGraph graph, boolean shadow, AsyncOcclusionMode mode, @Nullable SectionTicker sectionTicker) {
        this.graph = graph;
        this.lattice = graph.getLattice();
        this.shadow = shadow;
        this.async = mode == AsyncOcclusionMode.EVERYTHING || (shadow && mode == AsyncOcclusionMode.ONLY_SHADOW);
        this.sectionTicker = sectionTicker;
        this.renderLists = SortedRenderLists.empty();
        this.rebuildLists = ChunkRebuildLists.empty();
    }

    /** Installs the renderer's optional terrain policy on the render thread. */
    public void setTerrainPipeline(@Nullable TerrainPipeline pipeline) {
        if (this.terrainPipeline == pipeline) {
            return;
        }
        this.finishPreviousGraphUpdate();
        this.terrainPipeline = pipeline;
        this.terrainView = null;
        this.terrainLists = null;
        this.tickedTerrainLists = null;
        this.debugStatistics = null;
        this.needsUpdate = true;
    }

    /** Selects the camera identity used by the next list read. */
    public void setTerrainView(@Nullable TerrainView view) {
        if (this.terrainView != view) {
            this.terrainView = view;
            if (view == null) this.terrainLists = null;
            this.debugStatistics = null;
        }
    }

    /** Replacing only indices invalidates prepared commands without changing the search's section identities. */
    public void invalidateTerrainLists(boolean geometryChanged) {
        if (this.terrainPipeline != null) {
            this.terrainInvalidation++;
            this.terrainLists = null;
            this.debugStatistics = null;
            this.needsUpdate |= geometryChanged;
        }
    }

    /** Returns the native list or the current view's shared derived list. */
    public SortedRenderLists getRenderLists() {
        var pipeline = this.terrainPipeline;
        var view = this.terrainView;
        if (pipeline == null || view == null) {
            return this.renderLists;
        }
        long epoch = pipeline.viewEpoch();
        var current = this.reuseTerrainLists(pipeline, view, epoch);
        if (current != null) return current;
        this.terrainLists = this.renderLists.deriveTerrain(this, view, pipeline, epoch);
        this.terrainListsEpoch = epoch;
        this.debugStatistics = null;
        return this.terrainLists;
    }

    private @Nullable SortedRenderLists reuseTerrainLists(TerrainPipeline pipeline, TerrainView view, long epoch) {
        var previous = this.terrainLists;
        if (previous != null && this.terrainListsEpoch == epoch) {
            if (previous.terrainView() == view) return previous;
            if (pipeline.canReuseVisibility(previous.terrainView(), view)) {
                var current = previous.forView(view);
                if (this.tickedTerrainLists == previous) this.tickedTerrainLists = current;
                return this.terrainLists = current;
            }
        }
        return null;
    }

    /** Sorting precedes the next search. Avoid deriving a full draw list which that search would immediately retire. */
    public void visitDynamicSort(TerrainRenderPass translucentPass, Consumer<RenderSection> visitor) {
        var pipeline = this.terrainPipeline;
        var view = this.terrainView;
        var selected = pipeline == null || view == null ? this.renderLists
                : this.reuseTerrainLists(pipeline, view, pipeline.viewEpoch());
        if (selected != null && !hasSortedPass(selected.getPasses())) return;
        var source = selected != null ? selected : this.renderLists;
        for (int i = 0, count = source.getNumRegions(); i < count; i++) {
            var entry = source.getRegion(i);
            var region = entry.getRegion();
            if (!region.hasSectionsInPass(translucentPass)
                    && (pipeline == null || !region.hasSortedPass())) continue;
            if (selected == null) entry.visitDynamicSort(view, pipeline, visitor);
            else entry.visitSelectedDynamicSort(visitor);
        }
    }

    private static boolean hasSortedPass(Iterable<TerrainRenderPass> passes) {
        for (var pass : passes) if (pass.isSorted()) return true;
        return false;
    }

    boolean isCurrentTerrainLists(SortedRenderLists lists, long epoch) {
        var pipeline = this.terrainPipeline;
        var view = lists.terrainView();
        if (this.terrainLists != lists || this.terrainView != view || pipeline == null
                || pipeline != lists.terrainPipeline() || this.terrainListsEpoch != epoch) return false;
        long invalidation = this.terrainInvalidation;
        return pipeline.viewEpoch() == epoch && this.terrainPipeline == pipeline && this.terrainView == view
                && this.terrainLists == lists && this.terrainListsEpoch == epoch && this.terrainInvalidation == invalidation;
    }

    /** Saves the enclosing search publication across nested viewport setup. */
    public TerrainScope saveTerrainView() {
        if (this.terrainPipeline == null) {
            return NO_TERRAIN_SCOPE;
        }
        this.finishPreviousGraphUpdate();
        var retained = this.lattice.retainVisibility(this.visibilitySnapshot, this.shadow);
        var saved = new ViewState(this.terrainView, this.renderLists, this.terrainLists, this.terrainListsEpoch,
                this.rebuildLists, this.visibilitySnapshot, this.lastUpdatedFrame, this.submittedTerrainFrustumBypass,
                this.publishedTerrainFrustumBypass, this.needsUpdate, this.terrainInvalidation, this.publishedSlot);
        this.publishedSlot = null;
        this.rebuildLists = ChunkRebuildLists.empty();
        this.rebuildGeneration++;
        this.needsUpdate = true;
        return () -> {
            try (retained) {
                this.restoreTerrainView(saved);
            }
        };
    }

    private void restoreTerrainView(ViewState saved) {
        try {
            this.finishPreviousGraphUpdate();
        } finally {
            this.renderListPool.releaseCapturedSearch(this.publishedSlot);
            this.publishedSlot = saved.slot();
            this.terrainView = saved.view();
            this.renderLists = saved.renderLists();
            boolean invalidated = this.terrainInvalidation != saved.invalidation();
            this.terrainLists = invalidated ? null : saved.terrainLists();
            this.terrainListsEpoch = saved.epoch();
            this.rebuildLists = saved.rebuildLists();
            this.rebuildGeneration++;
            this.visibilitySnapshot = saved.visibility();
            this.lastUpdatedFrame = saved.frame();
            this.submittedTerrainFrustumBypass = saved.submittedFrustumBypass();
            this.publishedTerrainFrustumBypass = saved.publishedFrustumBypass();
            this.needsUpdate = saved.needsUpdate() || invalidated;
            this.debugStatistics = null;
        }
    }

    private record ViewState(@Nullable TerrainView view, SortedRenderLists renderLists,
                             @Nullable SortedRenderLists terrainLists, long epoch, ChunkRebuildLists rebuildLists,
                             SectionLattice.VisibilitySnapshot visibility, int frame, boolean submittedFrustumBypass,
                             boolean publishedFrustumBypass, boolean needsUpdate, long invalidation,
                             @Nullable RenderListPool.Slot slot) {
    }

    /** Checks the frustum mode of the latest terrain search, including one still in flight. */
    public boolean hasSubmittedTerrainMode(Viewport viewport) {
        return this.submittedTerrainFrustumBypass == viewport.bypassesTerrainFrustumCulling();
    }

    /** Checks the frustum mode of the terrain lists available for drawing. */
    public boolean hasPublishedTerrainMode(Viewport viewport) {
        return this.publishedTerrainFrustumBypass == viewport.bypassesTerrainFrustumCulling();
    }

    /**
     * Start a terrain search after the shared window and its render regions have been prepared.
     */
    public void startGraphUpdate(Viewport viewport, int frame, int regionIdsLength, float searchDistance, boolean useOcclusionCulling, int targetQueueSize) {
        this.startGraphUpdate(viewport, frame, regionIdsLength, searchDistance, useOcclusionCulling, true, targetQueueSize);
    }

    public void startGraphUpdate(Viewport viewport, int frame, int regionIdsLength, float searchDistance,
                                 boolean useOcclusionCulling, boolean allowFrustumClamping, int targetQueueSize) {
        if (this.shadow) {
            throw new IllegalStateException("startGraphUpdate is for the terrain pass; use startShadowGraphUpdate");
        }

        this.submitSearch(frame, regionIdsLength, targetQueueSize, viewport, visitor ->
                this.lattice.findVisible(visitor, viewport, searchDistance, regionIdsLength, useOcclusionCulling, allowFrustumClamping, frame));
    }

    /**
     * Start the shadow search. Only valid on the shadow manager, and only after the terrain manager has submitted
     * its search for this frame.
     *
     * <p>The lattice window is a resource shared with the terrain pass, and a search reads it for its whole
     * duration: this manager must not prepare it here, because the terrain search for this frame has already been
     * submitted and may still be running. All viewports share the result of {@link #prepareSearchWindow}.
     *
     * @param receiverViewport snapshot of the bounded player view for receiver searches after a terrain frustum bypass
     * @param lightVector unit vector toward the shadow light, or {@code null} to run the frustum-only scan instead
     */
    public void startShadowGraphUpdate(@Nullable Viewport receiverViewport, Viewport shadowViewport, int frame, int regionIdsLength,
                                       float searchDistance, @Nullable Vector3fc lightVector, int targetQueueSize) {
        if (!this.shadow) {
            throw new IllegalStateException("startShadowGraphUpdate is for the shadow pass; use startGraphUpdate");
        }

        this.submitSearch(frame, regionIdsLength, targetQueueSize, shadowViewport, visitor ->
                this.lattice.findShadowVisible(visitor, receiverViewport, shadowViewport,
                        searchDistance, regionIdsLength, lightVector, frame));
    }

    /**
     * Prepare the shared lattice window so searches rooted at {@code viewports} can run against it.
     *
     * <p>Called once per frame, for every viewport that frame will search, before any of its searches is submitted,
     * so that no window rebase can run while a search is reading the lattice. See {@link SectionGraph#prepareWindow}.
     */
    public SectionLattice.SectionRange prepareSearchWindow(float searchDistance, Viewport... viewports) {
        Vector3ic[] cameras = new Vector3ic[viewports.length];

        for (int i = 0; i < viewports.length; i++) {
            cameras[i] = viewports[i].getChunkCoord();
        }

        this.graph.prepareWindow(searchDistance, cameras);
        return this.lattice.sectionRange();
    }

    private void submitSearch(int frame, int regionIdsLength, int targetQueueSize, Viewport viewport,
                              Function<VisibleChunkCollector, SectionLattice.VisibilitySnapshot> search) {
        if (this.currentOcclusionFuture != null) {
            throw new IllegalStateException("Occlusion work in progress while trying to submit next task");
        }

        var pipeline = this.terrainPipeline;
        boolean captureTerrain = pipeline != null;
        var order = captureTerrain ? pipeline.order(TerrainOrder.Stage.VISIBLE, false) : null;
        var slot = captureTerrain ? this.renderListPool.beginCapturedSearch(regionIdsLength)
                : this.renderListPool.beginSearch(regionIdsLength);
        var visitor = new VisibleChunkCollector(this.lattice, slot, targetQueueSize, viewport.getBlockCoord(),
                captureTerrain, order, captureTerrain && pipeline.observesRequests());

        final long submittedFrame = RenderFrames.current();
        final boolean timed = RenderProfiling.isEnabled();
        final long submittedAt = timed ? System.nanoTime() : 0;
        Supplier<VisibleChunkCollector> occlusionTask = () -> {
            final long token = timed ? RenderProfiling.beginCpu(OCCLUSION_SEARCH, submittedFrame,
                Math.max(0, System.nanoTime() - submittedAt)) : 0;
            try {
                if (token != 0) RenderProfiling.detail(token, this.shadow ? "shadow" : "terrain");
                this.pendingVisibilitySnapshot = search.apply(visitor);
            } finally {
                RenderProfiling.endCpu(token);
            }

            visitor.finishRebuildLists();

            if (!captureTerrain && this.sectionTicker != null) {
                this.sectionTicker.onRenderListUpdated(visitor.getSortedRenderLists());
            }

            return visitor;
        };

        this.pendingLastUpdatedFrame = frame;
        this.submittedTerrainFrustumBypass = viewport.bypassesTerrainFrustumCulling();
        this.currentOcclusionFuture = this.graph.submit(occlusionTask, this.async);
        if (captureTerrain) this.pendingSlot = slot;

        if (!this.async) {
            this.finishPreviousGraphUpdate();
        }

        this.needsUpdate = false;
    }

    public void finishPreviousGraphUpdate() {
        if (currentOcclusionFuture != null) {
            try {
                VisibleChunkCollector visitor = currentOcclusionFuture.join();
                this.renderLists = visitor.createRenderLists();
                if (this.pendingSlot != null) {
                    this.renderListPool.releaseCapturedSearch(this.publishedSlot);
                    this.publishedSlot = this.pendingSlot;
                }
                this.rebuildLists = visitor.getRebuildLists();
                this.rebuildGeneration++;
                if (this.terrainPipeline != null) visitor.notifyQueued(this.terrainPipeline);
                this.terrainLists = null;
                this.visibilitySnapshot = this.pendingVisibilitySnapshot;
                this.publishedTerrainFrustumBypass = this.submittedTerrainFrustumBypass;
                this.lastUpdatedFrame = this.pendingLastUpdatedFrame;
                this.debugStatistics = null;
            } finally {
                this.pendingSlot = null;
                this.pendingVisibilitySnapshot = null;
                this.currentOcclusionFuture = null;
                this.graph.onSearchJoined();
            }
        }

        // Run tasks deferred while searches were in flight. The join() above establishes happens-before,
        // so the search thread's writes to the lattice arrays are visible here. A no-op while the other
        // pass's search is still running.
        this.graph.runDeferredTasks();
    }

    public void destroy() {
        if (currentOcclusionFuture != null) {
            try {
                currentOcclusionFuture.join();
            } finally {
                this.currentOcclusionFuture = null;
                this.pendingVisibilitySnapshot = null;
                this.graph.onSearchJoined();
            }
        }
        this.terrainView = null;
        this.terrainLists = null;
        this.tickedTerrainLists = null;
    }

    public boolean isSectionVisible(int x, int y, int z) {
        return this.visibilitySnapshot.isSectionVisible(x, y, z, this.lastUpdatedFrame);
    }

    public void tickVisibleRenders() {
        if (this.sectionTicker != null) {
            if (this.terrainPipeline != null) {
                var lists = this.getRenderLists();
                if (lists != this.tickedTerrainLists) {
                    this.sectionTicker.onTerrainListUpdated(lists.lists());
                    this.tickedTerrainLists = lists;
                }
            }
            this.sectionTicker.tickVisibleRenders();
        }
    }


    public RenderListDebugStatistics getDebugStatistics() {
        if (this.terrainLists != null && !this.terrainLists.terrainCurrent()) this.debugStatistics = null;
        if (this.debugStatistics == null) {
            this.debugStatistics = computeDebugStatistics();
        }
        return this.debugStatistics;
    }

    public String getTickerDebugString() {
        if (this.sectionTicker == null) {
            return "";
        }
        return this.sectionTicker.getDebugString();
    }

    /** Current raster buffer size as {@code width x height} in pixels, or null when raster culling is off. */
    public @Nullable String rasterBufferSize() {
        return this.lattice.rasterBufferSize();
    }

    public int rasterBacktrackCount() {
        return this.lattice.rasterBacktrackCount();
    }

    private RenderListDebugStatistics computeDebugStatistics() {
        Object2IntOpenHashMap<TerrainRenderPass> renderPassCounts = new Object2IntOpenHashMap<>();

        var renderLists = this.getRenderLists();
        var iterator = renderLists.iterator();

        int[] sectionCounts = new int[SortState.DEBUG_NAMES.length];

        boolean isSorting = renderLists.getPasses().stream().anyMatch(TerrainRenderPass::isSorted);

        while (iterator.hasNext()) {
            var renderList = iterator.next();

            if (renderList.getSectionsWithGeometryCount() == 0) {
                continue;
            }

            var region = renderList.getRegion();

            for (TerrainRenderPass pass : region.getPasses()) {
                int numToAdd = 0;
                var storage = region.getStorage(pass);
                var iter = Objects.requireNonNull(renderList.sectionsWithGeometryIterator());

                while (iter.hasNext()) {
                    int sectionIndex = iter.nextByteAsInt();
                    if (storage.getSliceMask(sectionIndex) != 0
                        && (this.terrainPipeline == null || renderList.terrainSection(sectionIndex) != null)) {
                        numToAdd++;
                    }
                }

                if (numToAdd > 0) {
                    renderPassCounts.addTo(pass, numToAdd);
                }
            }

            if (isSorting) {
                var iter = Objects.requireNonNull(renderList.sectionsWithGeometryIterator());

                while (iter.hasNext()) {
                    int sectionIndex = iter.nextByteAsInt();
                    var section = this.terrainPipeline == null ? region.getSection(sectionIndex)
                        : renderList.terrainSection(sectionIndex);

                    if(section == null || section.getHighestSortingIndex() == RenderSection.NO_TRANSLUCENT_GEOMETRY) {
                        continue;
                    }

                    sectionCounts[section.getHighestSortingIndex()]++;
                }
            }
        }

        return new RenderListDebugStatistics(renderPassCounts, sectionCounts);
    }
}
