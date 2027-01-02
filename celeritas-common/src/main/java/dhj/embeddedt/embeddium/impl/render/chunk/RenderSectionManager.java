package dhj.embeddedt.embeddium.impl.render.chunk;

import java.util.LinkedHashMap;

import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebugHooks;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProvider;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProviderHolder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainAccess;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.common.util.MathUtil;
import dhj.embeddedt.embeddium.impl.common.util.TimeUtil;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.GlobalChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJob;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobMetricsTracker;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobTyped;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderSortTask;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionGraph;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionTicker;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.metrics.RasterPerfStatsDiffer;
import dhj.embeddedt.embeddium.impl.render.chunk.metrics.RenderSectionMetricsTracker;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.RasterOccluder;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice.SectionRange;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegionManager;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.CutPlaneIndex;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.PartitionTree;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.render.viewport.frustum.ShadowSearchFrustum;
import dhj.embeddedt.embeddium.impl.util.PositionUtil;
import dhj.embeddedt.embeddium.impl.util.suppliers.ExpiringSupplier;
import grondag.bitraster.AbstractRasterizer;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import it.unimi.dsi.fastutil.objects.ReferenceArraySet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceSet;
import it.unimi.dsi.fastutil.objects.ReferenceSets;
import lombok.Getter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.MustBeInvokedByOverriders;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3ic;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public abstract class RenderSectionManager {
    /**
     * When true, the section manager will continuously mark all sections as needing to be remeshed whenever the
     * update queue empties.
     */
    protected static final boolean CONTINUOUSLY_REMESH_WORLD = false;

    /**
     * How many frames' worth of dispatch the BFS may collect into the initial-build list. The list only needs to
     * outlast the interval between graph updates, and an overflow re-marks the graph dirty as soon as results are
     * uploaded, so a small multiple of the in-flight target is sufficient.
     */
    private static final int REBUILD_LIST_FRAMES = 2;

    private static final Logger LOGGER = LogManager.getLogger(RenderSectionManager.class);

    private final ChunkBuilder builder;

    private final Thread renderThread = Thread.currentThread();

    private final RenderRegionManager regions;
    private @Nullable TerrainAccessImpl terrain;
    private @Nullable TerrainView mainView;
    private @Nullable TerrainView shadowView;
    private @Nullable TerrainView pendingView;
    private long nextView;
    private boolean separateView;

    private final Long2ReferenceMap<RenderSection> sectionByPosition = new Long2ReferenceOpenHashMap<>();

    private final ConcurrentLinkedDeque<ChunkJobResult<? extends ChunkTaskOutput>> buildResults = new ConcurrentLinkedDeque<>();
    private final ConcurrentLinkedDeque<Runnable> asyncSubmittedTasks = new ConcurrentLinkedDeque<>();

    /**
     * The chunk render backend of this manager. Subclasses extend it with backend state of their own, which they have
     * to reach through the instance this manager searched the frame for.
     */
    protected final ChunkRenderer chunkRenderer;

    private final int renderDistance;

    /** {@link #cameraPosition}, rounded down to block coordinates */
    protected @Nullable Vector3ic cameraBlockPosition;

    protected Vector3d cameraPosition = new Vector3d();

    /** last frame's exact camera position */
    protected @Nullable Vector3d previousCameraPosition;

    private final CutPlaneIndex<RenderSection> cutPlaneIndex = new CutPlaneIndex<>();

    private final ChunkJobMetricsTracker.MetricsData treeSortMetrics = new ChunkJobMetricsTracker.MetricsData();
    private long treeStatsWindowStart = System.nanoTime();
    private int treeTriggersThisSecond, treeTriggersLastSecond;

    @Getter
    private final RenderPassConfiguration<?> renderPassConfiguration;

    private final Set<TerrainRenderPass> disabledRenderPasses;

    private final SectionColumns sectionColumns;

    // Lattice and search thread shared by the terrain and shadow passes.
    private final SectionGraph sectionGraph;

    protected final RenderListManager renderListManager;

    @Nullable
    protected final RenderListManager shadowRenderListManager;

    // Normalizes the two external frame counters (terrain pass and shadow pass) into one strictly
    // increasing sequence; every frame number archived or compared by this manager comes from it.
    private final SectionFrameClock frameClock = new SectionFrameClock();

    // Set by the shadow pass, which precedes the terrain pass in a frame and submits both searches. The terrain
    // pass of the same frame then skips re-running the search.
    private boolean shadowPassRanThisFrame;

    // Set when updateChunks waited on rebuilds; cleared by the upload that applies their results.
    private boolean blockingResultsPending;
    private boolean immediateWaitActive;
    private int managedBlockDepth;

    // Shared by every section (one allocation, not one per section); installed on each RenderSection so its
    // packedMetadata changes fan out to the list manager mirror(s).
    private final RenderSection.MetadataSink metadataSink = this::pushSectionMetadata;

    protected final ReferenceSet<RenderSection> sectionsWithGlobalEntities = new ReferenceOpenHashSet<>();


    protected final ReferenceSet<RenderSection> sectionsRequestingUpdate = new ReferenceOpenHashSet<>();

    @Getter
    protected final ChunkJobMetricsTracker jobMetricsTracker = new ChunkJobMetricsTracker();

    @Getter
    protected final RenderSectionMetricsTracker sectionMetricsTracker = new RenderSectionMetricsTracker();

    /**
     * GLSM perf report extension, kept as a field so {@link #destroy()} can deregister the identical
     * instance. Registered and invoked on the render thread, matching GLSMPerfDebugHooks' threading contract.
     */
    private final Supplier<Map<String, Number>> perfStatsProvider = this::collectPerfStats;

    private final RasterPerfStatsDiffer rasterStatsDiffer = new RasterPerfStatsDiffer();

    @Deprecated
    public RenderSectionManager(RenderPassConfiguration<?> configuration, Supplier<ChunkBuildContext> contextSupplier,
                                BiFunction<RenderDevice, RenderPassConfiguration<?>, ChunkRenderer> chunkRenderer,
                                int renderDistance, CommandList commandList, int minSection, int maxSection,
                                int requestedThreads) {
        this(configuration, contextSupplier, chunkRenderer, renderDistance, commandList, minSection, maxSection, requestedThreads, false);
    }

    public RenderSectionManager(RenderPassConfiguration<?> configuration, Supplier<ChunkBuildContext> contextSupplier,
                                BiFunction<RenderDevice, RenderPassConfiguration<?>, ChunkRenderer> chunkRenderer,
                                int renderDistance, CommandList commandList, int minSection, int maxSection,
                                int requestedThreads, boolean hasShadowPass) {
        this.chunkRenderer = chunkRenderer.apply(RenderDevice.INSTANCE, configuration);

        this.renderPassConfiguration = configuration;

        this.builder = new ChunkBuilder(this::managedBlock, contextSupplier, requestedThreads);

        this.renderDistance = renderDistance;

        this.regions = new RenderRegionManager(commandList, this.renderPassConfiguration);

        this.sectionColumns = new SectionColumns(minSection, maxSection, renderDistance,
                this::onSectionAdded, this::onSectionRemoved);
        AsyncOcclusionMode asyncMode = this.getAsyncOcclusionMode();
        this.sectionGraph = new SectionGraph(minSection, maxSection, asyncMode, hasShadowPass, this.useRasterOcclusionCulling());
        this.renderListManager = new RenderListManager(this.sectionGraph, false, asyncMode, this.createSectionTicker());
        if (hasShadowPass) {
            this.shadowRenderListManager = new RenderListManager(this.sectionGraph, true, asyncMode, this.createSectionTicker());
        } else {
            this.shadowRenderListManager = null;
        }

        this.disabledRenderPasses = new ReferenceArraySet<>();

        GLSMPerfDebugHooks.addStatsProvider(this.perfStatsProvider);
    }

    protected abstract AsyncOcclusionMode getAsyncOcclusionMode();

    /** Called once by the host after its world and snapshot cache are ready. */
    protected final void openTerrainPipeline(Function<TerrainAccess, TerrainPipeline> factory) {
        var access = new TerrainAccessImpl(this, factory);
        if (access.pipeline == null) return;
        this.terrain = access;
        this.builder.setTerrainPipeline(access.pipeline);
        this.regions.enableTerrainTransactions(new RenderRegionManager.TerrainPublication() {
            @Override
            public void publish(Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> outputs,
                                Consumer<Throwable> rollbackRows) {
                publishTerrain(outputs, rollbackRows);
            }

            @Override
            public void retry(TerrainTask task) {
                access.retry(task);
            }
        });
        this.renderListManager.setTerrainPipeline(access.pipeline);
        if (this.shadowRenderListManager != null) this.shadowRenderListManager.setTerrainPipeline(access.pipeline);
    }

    /** Returns the same client policy for the lifetime of this renderer, or null on the native path. */
    public final @Nullable TerrainPipeline terrainPipeline() {
        return this.terrain == null ? null : this.terrain.pipeline;
    }

    /** Bind the search to this camera before setup can read the previous frame's lists. */
    public final void beginTerrainView(Viewport viewport, int frame, boolean primary, boolean shadow, boolean portal) {
        if (this.terrain == null) return;
        this.regions.clearViewIndices();
        var view = new TerrainView(++this.nextView, viewport, frame, primary, shadow, portal);
        this.pendingView = view;
        this.separateView = !shadow && (!primary || this.mainView != null && !this.mainView.primary());
        if (this.separateView) {
            this.finishAllGraphUpdates();
            this.shadowPassRanThisFrame = false;
            this.markGraphDirty();
        }
        (shadow ? this.shadowRenderListManager : this.renderListManager).setTerrainView(view);
    }

    public final void endTerrainSetup(boolean shadow) {
        if (this.terrain == null) return;
        var view = Objects.requireNonNull(this.pendingView, "Missing terrain setup");
        if (view.shadow() != shadow) throw new IllegalStateException("Mismatched terrain pass");
        if (this.separateView) this.finishAllGraphUpdates();
        this.terrain.pipeline.viewReady(view);
        if (shadow) this.shadowView = view;
        else this.mainView = view;
        this.pendingView = null;
        this.separateView = false;
    }

    public final void abortTerrainSetup(boolean shadow) {
        if (this.terrain == null) return;
        this.pendingView = null;
        this.separateView = false;
        (shadow ? this.shadowRenderListManager : this.renderListManager).setTerrainView(shadow ? this.shadowView : this.mainView);
        this.markGraphDirty();
    }

    /** Captures the publication and camera used by an enclosing world pass. */
    public TerrainScope saveTerrainView() {
        this.finishAllGraphUpdates();
        TerrainScope main = this.renderListManager.saveTerrainView();
        TerrainScope shadow = null;
        TerrainScope indices = null;
        try {
            if (this.shadowRenderListManager != null) shadow = this.shadowRenderListManager.saveTerrainView();
            indices = this.regions.saveViewIndices();
            return this.saveTerrainCamera(main, shadow, indices, this.sectionColumns.saveRange());
        } catch (RuntimeException | Error failure) {
            try (main; TerrainScope restoreShadow = shadow; TerrainScope restoreIndices = indices) {
                throw failure;
            }
        }
    }

    private TerrainScope saveTerrainCamera(TerrainScope main, @Nullable TerrainScope shadow,
                                           TerrainScope indices, TerrainScope window) {
        var savedMain = this.mainView;
        var savedShadow = this.shadowView;
        var pending = this.pendingView;
        var separate = this.separateView;
        var position = this.cameraPosition;
        var previous = this.previousCameraPosition;
        var block = this.cameraBlockPosition;
        var ranShadow = this.shadowPassRanThisFrame;
        this.shadowPassRanThisFrame = false;
        return () -> {
            try (indices; main; shadow; window) {
                this.finishAllGraphUpdates();
            } finally {
                this.mainView = savedMain;
                this.shadowView = savedShadow;
                this.pendingView = pending;
                this.separateView = separate;
                this.cameraPosition = position;
                this.previousCameraPosition = previous;
                this.cameraBlockPosition = block;
                this.shadowPassRanThisFrame = ranShadow;
                this.markGraphDirty();
            }
        };
    }

    /** Global block entities are not enumerated through the camera's culled section list. */
    public final boolean terrainVisible(RenderSection section) {
        if (this.terrain == null) return true;
        var view = this.isInShadowPass() ? this.shadowView : this.mainView;
        return view != null && section.ownsTerrainSlot()
            && this.terrain.pipeline.visible(view, section);
    }

    private void invalidateTerrainLists(boolean geometryChanged) {
        this.renderListManager.invalidateTerrainLists(geometryChanged);
        if (this.shadowRenderListManager != null) this.shadowRenderListManager.invalidateTerrainLists(geometryChanged);
    }

    protected @Nullable SectionTicker createSectionTicker() {
        return null;
    }

    public void managedBlock(BooleanSupplier isDone) {
        this.managedBlockDepth++;
        try {
            while (!isDone.getAsBoolean()) {
                Runnable task = this.asyncSubmittedTasks.poll();
                if (task != null) {
                    task.run();
                } else {
                    LockSupport.parkNanos("Wait", 100000L);
                }
            }
        } finally {
            this.managedBlockDepth--;
        }
    }

    public void runAsyncTasks() {
        Runnable task;

        while ((task = this.asyncSubmittedTasks.poll()) != null) {
            task.run();
        }
        if (RenderProfiling.isEnabled()) {
            RenderProfiling.set(ProfileGauge.CHUNK_QUEUE_LENGTH, this.builder, this.builder.getScheduledJobCount());
            RenderProfiling.set(ProfileGauge.CHUNK_WORKERS_BUSY, this.builder, this.builder.getBusyThreadCount());
        }
    }

    /**
     * Whether terrain is being rendered for shadows.
     */
    public boolean isInShadowPass() {
        return false;
    }

    protected boolean isDebugInfoShown() {
        return false;
    }

    /** Invalidates a reused terrain search when the same renderer changes view frustum mode. */
    public void prepareTerrainFrustumMode(Viewport viewport) {
        if (!this.renderListManager.hasSubmittedTerrainMode(viewport)) {
            this.markGraphDirty();
            this.shadowPassRanThisFrame = false;
        }
    }

    /** Waits only for the terrain lists when the published lists use another frustum mode. */
    public void finishTerrainFrustumTransition(Viewport viewport) {
        if (!this.renderListManager.hasPublishedTerrainMode(viewport)) {
            this.renderListManager.finishPreviousGraphUpdate();
        }
    }

    /**
     * Terrain-pass update: run the terrain search (unless the shadow pass already ran it this frame) and the
     * per-frame camera bookkeeping.
     */
    public void update(Viewport positionedViewport, int frame, boolean spectator) {
        // The terrain and shadow passes hand in independent frame counters (the shadow counter
        // restarts on pipeline rebuild); normalize to one monotonic sequence before any use.
        frame = this.frameClock.next(frame);

        // HBM-CE compatibility seam. MixinRenderSectionManager (hbm.mod.mixin.json) applies
        // @Redirect injections on this exact method body that rewrite the CameraTransform
        // x/y/z getfields below to its unsafe accessors (CeleritasCameraTransformAccess).
        // The reads must stay inline here — delegating to updateCameraPosition() leaves the
        // redirector with zero scanned targets and the mixin application aborts with a
        // Critical injection error, poisoning this class (NoClassDefFoundError during mod
        // construction). updateCameraPosition is kept for the shadow pass, which HBM-CE
        // does not redirect. See HbmCameraRedirectContractTest.
        if (!this.shadowPassRanThisFrame && (this.pendingView == null || this.pendingView.primary()
            || this.mainView == null || !this.mainView.primary())) {
            if (this.cameraBlockPosition != null) {
                this.previousCameraPosition = this.cameraPosition;
            }

            this.cameraBlockPosition = positionedViewport.getBlockCoord();
            var transform = positionedViewport.getTransform();
            this.cameraPosition = new Vector3d(transform.x, transform.y, transform.z);
        }

        if (this.shadowPassRanThisFrame) {
            // The shadow pass searched for this frame if the graph was dirty then. Any needsUpdate raised by
            // build results between the two passes carries over to the next frame.
            this.shadowPassRanThisFrame = false;
        } else {
            float searchDistance = this.getSearchDistance(null);
            this.prepareSearchWindow(searchDistance, positionedViewport);
            this.createTerrainRenderList(positionedViewport, searchDistance, frame, spectator);
        }

        if (this.pendingView == null || this.pendingView.primary()) this.checkTranslucencyChange();
    }

    /**
     * Shadow-pass update. The shadow pass runs before the terrain pass in a frame, so this first runs the terrain
     * search for the player viewport when one is due, then the shadow search.
     */
    public void updateForShadowPass(Viewport playerViewport, Viewport shadowViewport, int frame, boolean spectator) {
        if (this.shadowRenderListManager == null) {
            throw new IllegalStateException("No shadow pass configured");
        }

        // Same normalization as update(): both passes share the monotonic frame sequence.
        frame = this.frameClock.next(frame);

        this.prepareTerrainFrustumMode(playerViewport);
        this.updateCameraPosition(playerViewport);
        this.shadowPassRanThisFrame = true;

        // Both passes must see the same attached sections until their searches finish.
        final float searchDistance = this.getSearchDistance(null);
        this.prepareSearchWindow(searchDistance, playerViewport, shadowViewport);

        if (this.renderListManager.isNeedsUpdate()) {
            this.createTerrainRenderList(playerViewport, searchDistance, frame, spectator);
        }

        if (this.canSubmitShadowGraphSearch()) {
            this.submitShadowGraphSearch(playerViewport, shadowViewport, frame);
        }
    }

    /** When false, {@link #updateForShadowPass} keeps the previous shadow lists instead of searching again. */
    protected boolean canSubmitShadowGraphSearch() {
        return true;
    }

    protected void submitShadowGraphSearch(Viewport playerViewport, Viewport shadowViewport, int frame) {
        Vector3fc lightVector = null;

        if (shadowViewport.getFrustum() instanceof ShadowSearchFrustum searchFrustum && searchFrustum.supportsOcclusionSearch()) {
            lightVector = new Vector3f(searchFrustum.shadowLightX(), searchFrustum.shadowLightY(), searchFrustum.shadowLightZ());
        }

        // The window prepared above covers both viewports of this frame, so the distance this search runs with has
        // to be the one it was prepared for.
        Viewport receiverViewport = lightVector != null && playerViewport.bypassesTerrainFrustumCulling()
                ? this.captureShadowReceiverViewport(playerViewport) : null;
        this.shadowRenderListManager.startShadowGraphUpdate(receiverViewport, shadowViewport, frame,
                this.regions.getRegionIdsLength(), this.getSearchDistance(null), lightVector, this.getTargetQueueSize());
    }

    /** Supplies a stable bounded viewport for a receiver search that can run off the render thread. */
    protected Viewport captureShadowReceiverViewport(Viewport playerViewport) {
        return playerViewport;
    }

    /**
     * Shadow-pass camera bookkeeping. Not shared with {@link #update} any more: HBM-CE's
     * redirector must find the CameraTransform getfields inside {@code update}'s own body.
     */
    private void updateCameraPosition(Viewport positionedViewport) {
        if (this.cameraBlockPosition != null) {
            this.previousCameraPosition = this.cameraPosition;
        }

        this.cameraBlockPosition = positionedViewport.getBlockCoord();
        var transform = positionedViewport.getTransform();
        this.cameraPosition = new Vector3d(transform.x, transform.y, transform.z);
    }

    public boolean hasShadowPass() {
        return this.shadowRenderListManager != null;
    }

    /**
     * Whether the shadow pass has already run this frame, in which case the terrain pass must not join the
     * searches it submitted.
     */
    public boolean didShadowPassRunThisFrame() {
        return this.shadowPassRanThisFrame;
    }

    private void checkTranslucencyChange() {
        long now = System.nanoTime();
        if (now - this.treeStatsWindowStart >= ChunkJobMetricsTracker.OBSERVATION_COUNT_TIME) {
            this.treeTriggersLastSecond = this.treeTriggersThisSecond;
            this.treeTriggersThisSecond = 0;
            this.treeSortMetrics.flipInterval();
            this.treeStatsWindowStart = now;
        }

        if(cameraBlockPosition == null)
            return;

        int camSectionX = PositionUtil.posToSectionCoord(cameraPosition.x);
        int camSectionY = PositionUtil.posToSectionCoord(cameraPosition.y);
        int camSectionZ = PositionUtil.posToSectionCoord(cameraPosition.z);

        this.scheduleTranslucencyUpdates(camSectionX, camSectionY, camSectionZ);
        this.scheduleTreeSortedUpdates();
    }

    private static Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> filterChunkBuildResults(ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> outputs) {
        final var holderCount = outputs.size();
        // The caller still owns every result, even when the only mesh has already been superseded.
        var map = holderCount <= 1 ? null
                : new Reference2ReferenceLinkedOpenHashMap<RenderSection, ChunkJobResult.Success<? extends ChunkTaskOutput>>(holderCount);
        final Object[] holderArray = outputs.elements();
        for (int i = 0; i < holderCount; i++) {
            ChunkJobResult.Success<? extends ChunkTaskOutput> holder = (ChunkJobResult.Success<? extends ChunkTaskOutput>) holderArray[i];
            var output = holder.output();
            if (output.render.isDisposed()) {
                output.finishProfileTask(TaskEvent.Stage.DISCARDED_DISPOSED, 0, -1);
                releaseBuildCancellationToken(output);
                continue;
            }
            if (output.render.getLastBuiltFrame() > output.buildTime
                || (output instanceof ChunkBuildOutput buildOutput
                && output.render.getLastSubmittedBuildFrame() > buildOutput.buildTime)) {
                LOGGER.warn("Discarding stale chunk build result for section [{}, {}, {}]: buildTime={}, lastBuiltFrame={}, lastSubmittedFrame={}",
                    output.render.getChunkX(), output.render.getChunkY(), output.render.getChunkZ(),
                    output.buildTime, output.render.getLastBuiltFrame(), output.render.getLastSubmittedFrame());
                output.finishProfileTask(TaskEvent.Stage.DISCARDED_STALE, 0, -1);
                releaseBuildCancellationToken(output);
                continue;
            }

            if (holderCount == 1) return outputs;
            var render = output.render;
            var previousHolder = map.get(render);

            if (previousHolder == null || previousHolder.output().buildTime < output.buildTime) {
                if (previousHolder != null) previousHolder.output().finishProfileTask(TaskEvent.Stage.DISCARDED_SUPERSEDED, 0, -1);
                map.put(render, holder);
            } else {
                output.finishProfileTask(TaskEvent.Stage.DISCARDED_SUPERSEDED, 0, -1);
            }
        }

        return map == null ? Collections.emptyList() : map.values();
    }

    /**
     * Releases the section's build cancellation token when {@code output} belongs to the latest
     * submission. A stale result from an earlier submission must not clear the token of a newer
     * in-flight job, which is identified by a higher {@code lastSubmittedFrame}.
     */
    private static void releaseBuildCancellationToken(ChunkTaskOutput output) {
        var job = output.render.getBuildCancellationToken();
        if (job != null && output.buildTime >= output.render.getLastSubmittedFrame()) {
            output.render.setBuildCancellationToken(null);
        }
    }

    /**
     * Resorts tree-sorted sections whose cut planes this frame's movement crossed, visible or not
     */
    private void scheduleTreeSortedUpdates() {
        if (this.previousCameraPosition == null || this.cutPlaneIndex.size() == 0) {
            return;
        }

        this.cutPlaneIndex.query(
            this.previousCameraPosition.x, this.previousCameraPosition.y, this.previousCameraPosition.z,
            this.cameraPosition.x, this.cameraPosition.y, this.cameraPosition.z,
            section -> {
                this.treeTriggersThisSecond++;
                this.scheduleTreeSort(section);
            }
        );
    }

    /**
     * {@return true if the renderer should respect per-frame queue limits and not try to update as many chunks as
     * possible per frame}
     */
    protected boolean shouldRespectUpdateTaskQueueSizeLimit() {
        return true;
    }

    private void prepareSearchWindow(float searchDistance, Viewport... viewports) {
        SectionRange range = this.renderListManager.prepareSearchWindow(searchDistance, viewports);
        // Attaching a new band can allocate region IDs needed by both collectors.
        this.sectionColumns.move(range, this.sectionByPosition.values());
    }

    private void createTerrainRenderList(Viewport viewport, float searchDistance, int frame, boolean spectator) {
        // Capture both decisions before the asynchronous search starts. Angular clamping assumes
        // a common eye point even when section occlusion has already been disabled.
        boolean perspective = this.hasPerspectiveProjection();
        boolean useOcclusionCulling = perspective && this.shouldUseOcclusionCulling(viewport, spectator);

        this.renderListManager.startGraphUpdate(viewport, frame, this.regions.getRegionIdsLength(),
                searchDistance, useOcclusionCulling, perspective, this.getTargetQueueSize());
    }

    protected boolean hasPerspectiveProjection() {
        return true;
    }

    private int getTargetQueueSize() {
        if (this.shouldRespectUpdateTaskQueueSizeLimit()) {
            return (int) Math.min(Integer.MAX_VALUE, (long) this.builder.getTargetQueueSize() * REBUILD_LIST_FRAMES);
        } else {
            return Integer.MAX_VALUE;
        }
    }

    protected abstract boolean useFogOcclusion();

    protected abstract boolean useRasterOcclusionCulling();

    private float getSearchDistance(@Nullable Matrix4fc projectionMatrix) {
        float distance;

        if (this.hasPerspectiveProjection() && this.useFogOcclusion()) {
            distance = this.getEffectiveRenderDistance(projectionMatrix);
        } else {
            distance = this.getRenderDistance();
        }

        return distance;
    }

    protected abstract boolean shouldUseOcclusionCulling(Viewport viewport, boolean spectator);

    public abstract FogService getFogService();

    protected abstract boolean isSectionVisuallyEmpty(int x, int y, int z);

    /** Supplies the host's dimension identity for copied diagnostic section subjects. */
    protected Integer captureDimension() { return null; }

    public void onSectionAdded(int x, int y, int z) {
        long key = PositionUtil.packSection(x, y, z);

        if (this.sectionByPosition.containsKey(key)) {
            return;
        }

        RenderRegion region = this.regions.createForChunk(x, y, z);

        RenderSection renderSection = new RenderSection(region, x, y, z, captureDimension());
        if (this.terrain != null) renderSection.attachTerrain(new TerrainSection());
        region.addSection(renderSection);
        renderSection.setMetadataSink(this.metadataSink);

        this.sectionByPosition.put(key, renderSection);

        this.sectionGraph.attachRenderSection(renderSection);
        this.markGraphDirty();

        this.invalidateCachedSectionData(x, y, z);

        boolean empty = (this.terrain == null || !this.terrain.pipeline.deferEmpty(renderSection))
            && this.isSectionVisuallyEmpty(x, y, z);
        if (empty) {
            this.updateSectionInfo(renderSection, RenderSection.EMPTY_DATA);
        } else {
            renderSection.setPendingUpdate(ChunkUpdateType.INITIAL_BUILD);
        }
        if (this.terrain != null) this.terrain.pipeline.sectionAdded(renderSection, empty);

        ChunkAnimationProvider animationProvider = ChunkAnimationProviderHolder.getProvider();
        if (animationProvider != null) {
            animationProvider.onSectionAdded(renderSection);
        }

        this.markGraphDirty();
    }

    public void onSectionRemoved(int x, int y, int z) {
        if (this.terrain != null && this.getRenderSection(x, y, z) == null) return;
        RenderSection section = this.sectionByPosition.remove(PositionUtil.packSection(x, y, z));

        if (section == null) {
            return;
        }

        RenderRegion region = section.getRegion();

        if (this.terrain != null) {
            this.terrain.remove(section);
            this.sectionsRequestingUpdate.remove(section);
            section.setMetadataSink(null);
            this.invalidateTerrainLists(true);
        }
        if (region != null) {
            region.removeSection(section);
        }

        this.invalidateCachedSectionData(x, y, z);

        this.updateSectionInfo(section, null);

        this.sectionGraph.detachRenderSection(section);
        this.markGraphDirty();

        this.sectionMetricsTracker.removeSection(section);

        this.cutPlaneIndex.remove(section);

        section.delete();

        this.markGraphDirty();
    }

    /** Bind temporary indices across the compute walk, which reads all passes at once. */
    protected final @Nullable TerrainScope prepareTerrainIndices(SortedRenderLists lists, CameraTransform camera) {
        if (lists.terrainView() == null || lists.terrainView().primary()) return null;
        try (CommandList commands = RenderDevice.INSTANCE.createCommandList()) {
            return this.regions.useViewIndices(commands, lists, null, camera);
        }
    }

    public void renderLayer(ChunkRenderMatrices matrices, TerrainRenderPass pass, CameraTransform occlusionCamera, CameraTransform camera) {
        if (disabledRenderPasses.contains(pass)) {
            return;
        }

        RenderDevice device = RenderDevice.INSTANCE;
        CommandList commandList = device.createCommandList();

        long token = GpuTimings.begin(gpuStage(pass), pass.name());
        try {
            var lists = this.getRenderLists();
            if (this.terrain == null) {
                this.chunkRenderer.render(matrices, commandList, lists, pass, occlusionCamera, camera);
            } else if (lists.terrainView() != null) {
                try (TerrainScope scope = this.terrain.pipeline.enterView(lists.terrainView(), pass, camera);
                     TerrainScope indices = this.regions.useViewIndices(commandList, lists, pass, camera)) {
                    if (lists.terrainCurrent()) {
                        this.chunkRenderer.render(matrices, commandList, lists, pass, occlusionCamera, camera);
                    }
                }
            }
        } finally {
            try {
                GpuTimings.end(token);
            } finally {
                commandList.flush();
            }
        }
    }

    public boolean isSectionVisible(int x, int y, int z) {
        return this.getCurrentRenderListManager().isSectionVisible(x, y, z);
    }

    private boolean rebuildListHasUpdates() {
        var queues = this.getCurrentRenderListManager().getRebuildLists().byUpdateType();
        for (var type : ChunkUpdateType.VALUES) {
            if (canDispatch(type) && !queues.get(type).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void scheduleTranslucencyUpdates(int camSectionX, int camSectionY, int camSectionZ) {
        var renderListManager = this.getCurrentRenderListManager();
        var rebuildLists = renderListManager.getRebuildLists().byUpdateType();
        var allowImportant = allowImportantRebuilds();
        var translucentPass = this.renderPassConfiguration.defaultTranslucentMaterial().pass;
        renderListManager.visitDynamicSort(translucentPass, section -> {
            ChunkUpdateType update = ChunkUpdateType.getPromotionUpdateType(section.getPendingUpdate(), (allowImportant && this.shouldPrioritizeRebuild(section)) ? ChunkUpdateType.IMPORTANT_SORT : ChunkUpdateType.SORT);

            if (update == null) {
                // We wouldn't be able to resort this section anyway
                return;
            }

            double dx = cameraPosition.x - section.lastCameraX;
            double dy = cameraPosition.y - section.lastCameraY;
            double dz = cameraPosition.z - section.lastCameraZ;
            double camDelta = (dx * dx) + (dy * dy) + (dz * dz);

            if (camDelta < 1) {
                return;
            }

            boolean cameraChangedSection = camSectionX != PositionUtil.posToSectionCoord(section.lastCameraX) ||
                    camSectionY != PositionUtil.posToSectionCoord(section.lastCameraY) ||
                    camSectionZ != PositionUtil.posToSectionCoord(section.lastCameraZ);

            if (!cameraChangedSection && !section.isAlignedWithSectionOnGrid(camSectionX, camSectionY, camSectionZ)) {
                return;
            }

            section.setPendingUpdate(update);
            rebuildLists.get(update).enqueue(section);
            if (this.terrain != null) this.terrain.requestQueued(section, update);

            section.lastCameraX = cameraPosition.x;
            section.lastCameraY = cameraPosition.y;
            section.lastCameraZ = cameraPosition.z;
        });
    }

    public void updateChunks(boolean updateImmediately) {
        final long perfStart = GLSMPerfDebug.isEnabled() ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.CHUNK_UPDATE_CHUNKS) : 0L;
        try {
            this.updateChunks0(updateImmediately);
        } finally {
            GLSMPerfDebug.end(GLSMPerfDebug.Stage.CHUNK_UPDATE_CHUNKS, perfStart);
        }
    }

    private void updateChunks0(boolean updateImmediately) {
        if (this.terrain == null || !this.terrain.uploading) this.regions.update();
        this.jobMetricsTracker.tick();

        // Advance the scheduling controller once per frame, before any dispatch reads the budget. This runs only
        // on the main terrain pass so that an additional shadow pass in the same frame does not double-tick the
        // controller (which would halve its measured frame time); both passes share the same worker queue and
        // in-flight target.
        if (!this.isInShadowPass()) {
            this.builder.tickSchedulingBudget(this.jobMetricsTracker);
        }

        if (this.terrain != null) {
            this.terrain.beforeUpdate(this.getCurrentRenderListManager(), this.isInShadowPass());
        }
        this.promoteInterimRebuildList();

        if (!rebuildListHasUpdates()) {
            if (CONTINUOUSLY_REMESH_WORLD && !this.getCurrentRenderListManager().getRebuildLists().hasAdditionalUpdates()) {
                this.scheduleRebuildAll();
            }
            return;
        }

        this.submitChunkUpdates(updateImmediately);
    }

    /**
     * The first search for a capture view can discover sections after this frame's scheduling step.
     * Publish that search and drain its bounded batches before the view is read back. Uploading a
     * mesh can uncover more sections, so repeat the search without advancing the frame budget.
     */
    public void finishImmediateUpdates(Viewport viewport, int frame, boolean spectator) {
        this.finishAllGraphUpdates();
        this.uploadChunks();

        // Each batch should resolve at least one section. Never chase continuously dirtied geometry forever.
        for (int remaining = this.getTotalSections(); remaining >= 0; remaining--) {
            if (this.needsUpdate()) {
                this.update(viewport, frame, spectator);
                this.finishAllGraphUpdates();
            }
            if (this.finishVisibleTerrainJobs()) {
                this.uploadChunks();
                if (this.needsUpdate()) continue;
            }
            if (!this.rebuildListHasUpdates()) {
                return;
            }
            this.submitChunkUpdates(true);
            this.uploadChunks();
        }
        LOGGER.warn("Immediate terrain updates did not converge for frame {}", frame);
    }

    /** Join existing admissions visible in the current search before considering the rebuild lists drained. */
    private boolean finishVisibleTerrainJobs() {
        if (this.terrain == null || this.immediateWaitActive || this.managedBlockDepth != 0 || GlobalChunkBuildContext.get() != null
            || !this.canFinishVisibleTerrain()) return false;
        var selected = new ReferenceOpenHashSet<TerrainTask>();
        var jobs = new ObjectArrayList<ChunkJob>();
        for (RenderSection section : this.sectionByPosition.values()) {
            if (section.getBuildCancellationToken() instanceof ChunkJobTyped<?, ?> job && !job.isCancelled()
                && this.isSectionVisible(section.getChunkX(), section.getChunkY(), section.getChunkZ())) {
                var work = job.terrainTask();
                if (work != null && !work.type().isSort() && selected.add(work)) jobs.add(job);
            }
        }
        if (jobs.isEmpty()) return false;
        this.immediateWaitActive = true;
        try {
            this.builder.awaitExistingJobs(jobs);
            this.finishVisibleTerrain(selected);
            jobs.clear();
            for (TerrainTask work : selected) {
                ChunkJob finish = work.deferredFinish();
                if (finish != null) jobs.add(finish);
            }
            this.builder.awaitExistingJobs(jobs);
            return true;
        } finally {
            this.immediateWaitActive = false;
        }
    }

    protected boolean canFinishVisibleTerrain() {
        return true;
    }

    protected void finishVisibleTerrain(Set<TerrainTask> selected) {
    }

    private void submitChunkUpdates(boolean updateImmediately) {
        var blockingRebuilds = new ChunkJobCollector(Integer.MAX_VALUE, this.buildResults::add);
        try {
            this.dispatchChunkUpdates(updateImmediately, blockingRebuilds);
        } catch (RuntimeException | Error failure) {
            if (this.terrain != null) {
                // A later admission may fail after an earlier blocking job has already acquired a snapshot.
                try {
                    this.completeChunkUpdates(blockingRebuilds);
                } catch (RuntimeException | Error cleanup) {
                    if (failure != cleanup) failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
        this.completeChunkUpdates(blockingRebuilds);
    }

    private void dispatchChunkUpdates(boolean updateImmediately, ChunkJobCollector blockingRebuilds) {
        var deferredRebuilds = new ChunkJobCollector(this.normalRebuildBudget(), this.buildResults::add);

        this.dispatchUpdates(blockingRebuilds, ChunkUpdateType.IMPORTANT_REBUILD, true);
        this.dispatchUpdates(blockingRebuilds, ChunkUpdateType.IMPORTANT_SORT, true);

        this.dispatchUpdates(updateImmediately ? blockingRebuilds : deferredRebuilds, ChunkUpdateType.REBUILD, updateImmediately);
        if (this.terrain == null) {
            this.submitRebuildTasks(updateImmediately ? blockingRebuilds : deferredRebuilds, ChunkUpdateType.INITIAL_BUILD);
        }

        var deferredSorts = new ChunkJobCollector(this.builder.getSortSchedulingBudget(), this.buildResults::add);
        this.dispatchUpdates(updateImmediately ? blockingRebuilds : deferredSorts, ChunkUpdateType.SORT, updateImmediately);
    }

    /** Number of normal build jobs that can be offered to the executor in this update. */
    protected int normalRebuildBudget() {
        return this.builder.getSchedulingBudget();
    }

    private void completeChunkUpdates(ChunkJobCollector blockingRebuilds) {
        blockingRebuilds.awaitCompletion(this.builder);
        if (this.terrain != null && blockingRebuilds.hasSubmittedJobs()) this.finishBlockingTerrain();
        this.blockingResultsPending |= blockingRebuilds.hasSubmittedJobs();

        this.builder.tick();
    }

    /** Complete any render-thread captures handed off by this blocking submission. */
    protected void finishBlockingTerrain() {
    }

    private void dispatchUpdates(ChunkJobCollector collector, ChunkUpdateType type, boolean blocking) {
        if (this.terrain == null) {
            this.submitRebuildTasks(collector, type);
        } else if (canDispatch(type)) {
            var manager = this.getCurrentRenderListManager();
            this.terrain.submit(manager.getRebuildLists(), collector, type, manager.getLastUpdatedFrame(), blocking);
        }
    }

    private boolean canDispatch(ChunkUpdateType type) {
        return !type.isSort() || this.pendingView == null || this.pendingView.primary() || this.pendingView.shadow();
    }

    /** Whether updateChunks waited on rebuilds whose results have not been uploaded yet. */
    public boolean hasBlockingResultsPending() {
        return this.blockingResultsPending;
    }

    /** A synchronous empty result must also be uploaded before drawing a blocking update after shadows. */
    final void queueEmptyTerrainResult(ChunkBuildOutput output) {
        this.buildResults.add(new ChunkJobResult.Success<>(output, -1));
        this.blockingResultsPending |= output.terrainTask().blocking();
    }

    private void scheduleTreeSort(RenderSection section) {
        ChunkUpdateType update = ChunkUpdateType.getPromotionUpdateType(section.getPendingUpdate(),
            (allowImportantRebuilds() && this.shouldPrioritizeRebuild(section)) ? ChunkUpdateType.IMPORTANT_SORT : ChunkUpdateType.SORT);

        if (update == null) {
            // We wouldn't be able to resort this section anyway
            return;
        }

        section.setPendingUpdate(update);
        // Sorts order geometry for the player camera, so they go to the terrain queue even when build results are
        // processed during the shadow pass.
        this.renderListManager.getRebuildLists().byUpdateType().get(update).enqueue(Objects.requireNonNull(section));
        if (this.terrain != null) this.terrain.requestQueued(section, update);
    }

    /**
     * Inject sections that requested a rebuild between graph updates into the appropriate rebuild lists.
     */
    private void promoteInterimRebuildList() {
        if (this.sectionsRequestingUpdate.isEmpty()) {
            return;
        }

        var rebuildLists = this.getCurrentRenderListManager().getRebuildLists().byUpdateType();
        boolean graphUpdatePending = this.getCurrentRenderListManager().isNeedsUpdate();

        for (var section : this.sectionsRequestingUpdate) {
            var updateType = section.getPendingUpdate();
            if (updateType == null || section.terrainSuspended()) {
                continue;
            }
            if (!graphUpdatePending || updateType.isImportant()) {
                rebuildLists.get(updateType).enqueue(Objects.requireNonNull(section));
                if (this.terrain != null) this.terrain.requestQueued(section, updateType);
            }
        }

        this.sectionsRequestingUpdate.clear();
    }

    public final void tickVisibleRenders() {
        this.getCurrentRenderListManager().tickVisibleRenders();
    }

    public void uploadChunks() {
        if (this.terrain != null && this.terrain.uploading) return;
        this.blockingResultsPending = false;
        if (this.terrain != null) this.terrain.completeAbandoned();
        if (this.buildResults.isEmpty()) return;
        var results = this.collectChunkBuildResults();

        if (results.isEmpty()) {
            return;
        }

        Throwable failure = null;
        try {
            this.finishAllGraphUpdates();
            this.processChunkBuildResults(results);
        } catch (RuntimeException | Error cause) {
            failure = cause;
            throw cause;
        } finally {
            releaseResults(results, failure);
        }

        // Forcefully mark the graph as needing updates if the previous render list detected an overflow of the
        // update queue. This is necessary to queue those additional chunks. The terrain pass skips its upload after a
        // shadow pass, so the terrain lists are checked here too.
        if (this.renderListManager.getRebuildLists().hasAdditionalUpdates()
                || (this.isInShadowPass() && this.shadowRenderListManager != null
                    && this.shadowRenderListManager.getRebuildLists().hasAdditionalUpdates())) {
            this.markGraphDirty();
        }
    }

    private void processChunkBuildResults(ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> results) {
        if (this.terrain != null) {
            var selected = this.terrain.select(results);
            if (selected.isEmpty()) return;
            this.terrain.uploading = true;
            try (CommandList commands = RenderDevice.INSTANCE.createCommandList()) {
                this.regions.uploadMeshes(commands, selected, this::markGraphDirty);
            } catch (RuntimeException | Error failure) {
                boolean recovered = true;
                for (var result : selected) recovered &= result.output().terrainTask().fail(failure);
                if (!recovered) throw failure;
            } finally {
                this.terrain.uploading = false;
            }
            return;
        }
        var filtered = filterChunkBuildResults(results);

        this.regions.uploadMeshes(RenderDevice.INSTANCE.createCommandList(), filtered, this::markGraphDirty);

        for (var holder : filtered) {
            var result = holder.output();

            boolean latest = result.buildTime >= result.render.getLastSubmittedFrame();

            if (result instanceof ChunkBuildOutput buildResult) {
                boolean changed = this.updateSectionInfo(result.render, buildResult.info);

                if (changed) {
                    // The chunk graph must be rebuilt if the render section reports the info has changed. This
                    // could indicate an occlusion data update, block entity addition/removal, animated texture
                    // change, etc.
                    this.markGraphDirty();
                }

                // We only change the translucency info on full rebuilds, as sorts can keep using the same data
                this.updateTranslucencyInfo(result.render, buildResult.meshes, latest);
            }

            releaseBuildCancellationToken(result);

            result.render.setLastBuiltFrame(result.buildTime);
            this.sectionMetricsTracker.updateSectionBuildDuration(result.render, holder.executionTimeNanos());
        }
    }

    private record PreviousSection(ChunkTaskOutput output, BuiltRenderSectionData info, long geometry,
                                   Map<TerrainRenderPass, SortState.Resortable> sorts, int highest, int frame,
                                   double x, double y, double z, ChunkUpdateType pending, long revision) {
        PreviousSection(ChunkTaskOutput output, RenderSection section) {
            this(output, section.getBuiltContext(), section.terrainGeometryId(), section.getTranslucencySortStates(),
                section.getHighestSortingIndex(), section.getLastBuiltFrame(), section.lastCameraX, section.lastCameraY,
                section.lastCameraZ, section.getPendingUpdate(), section.terrain().revision);
        }
    }

    /** Publish client identities only after all matching rows and metadata are installed. */
    private void publishTerrain(Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> results,
                                Consumer<Throwable> rollbackRows) {
        var previous = new ObjectArrayList<PreviousSection>(results.size());
        int notified = 0;
        boolean geometryChanged = false;
        try {
            for (var holder : results) {
                var result = holder.output();
                var section = result.render;
                previous.add(new PreviousSection(result, section));
                if (result instanceof ChunkBuildOutput build) {
                    geometryChanged = true;
                    section.terrain().geometryId = result.terrainTask().serial();
                    this.applySectionInfo(section, build.info, false);
                    this.updateTranslucencyInfo(section, build.meshes, true);
                }
                section.setLastBuiltFrame(result.buildTime);
            }
            this.invalidateTerrainLists(geometryChanged);
            for (var holder : results) {
                var result = holder.output();
                requirePublishedOwner(result);
                notified++;
                result.terrainTask().work().published(result);
            }
            for (var holder : results) {
                var result = holder.output();
                requirePublishedOwner(result);
                this.sectionMetricsTracker.updateSectionBuildDuration(result.render, holder.executionTimeNanos());
            }
            for (var saved : previous) {
                if (saved.info() == null && saved.output() instanceof ChunkBuildOutput build) {
                    build.render.getRegion().updateSectionLoadTime(build.render);
                }
            }
        } catch (RuntimeException | Error failure) {
            rollbackRows.accept(failure);
            for (int i = previous.size() - 1; i >= 0; i--) {
                try {
                    this.restoreTerrainSection(previous.get(i));
                } catch (RuntimeException | Error cleanup) {
                    if (failure != cleanup) failure.addSuppressed(cleanup);
                }
            }
            this.invalidateTerrainLists(geometryChanged);
            while (notified > 0) {
                var result = previous.get(--notified).output();
                try {
                    result.terrainTask().work().withdrawn(result);
                } catch (RuntimeException | Error cleanup) {
                    if (failure != cleanup) failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    /** Client publication can consume its own ticket, so only check the renderer's identities here. */
    private static void requirePublishedOwner(ChunkTaskOutput result) {
        var task = result.terrainTask();
        long geometry = result instanceof ChunkSortOutput ? task.sourceGeometry() : task.serial();
        if (!result.render.ownsTerrainSlot() || result.render.terrainGeometryId() != geometry) {
            throw new IllegalStateException("Terrain owner changed during publication for " + result.render);
        }
    }

    private void restoreTerrainSection(PreviousSection saved) {
        var section = saved.output().render;
        if (!section.ownsTerrainSlot()) return;
        section.setLastBuiltFrame(saved.frame());
        if (saved.output() instanceof ChunkSortOutput) return;
        section.terrain().geometryId = saved.geometry();
        section.lastCameraX = saved.x();
        section.lastCameraY = saved.y();
        section.lastCameraZ = saved.z();
        if (section.terrain().revision == saved.revision()) section.setPendingUpdate(saved.pending());
        section.setTranslucencySortStates(saved.sorts(), saved.highest());
        this.applySectionInfo(section, saved.info(), false);
        this.cutPlaneIndex.remove(section);
        if (section.isTreeSorted()) {
            var trees = new ObjectArrayList<PartitionTree>();
            for (var state : saved.sorts().values()) trees.add((PartitionTree) state);
            this.cutPlaneIndex.put(section, PartitionTree.mergeCutPlanes(trees),
                section.getOriginX(), section.getOriginY(), section.getOriginZ());
        }
    }

    // Section MetadataSink: mirrors a section's packed metadata into the graph-search lattice on every
    // packedMetadata mutation (visibility/visuals via setInfo, pending update, build-in-flight).
    private void pushSectionMetadata(RenderSection section) {
        this.sectionGraph.updateSectionMetadata(section.getChunkX(), section.getChunkY(), section.getChunkZ(),
            section.getPackedMetadata(), this::markGraphDirty);
    }

    @MustBeInvokedByOverriders
    protected boolean updateSectionInfo(RenderSection render, @Nullable BuiltRenderSectionData info) {
        return this.applySectionInfo(render, info, true);
    }

    /** Run host callbacks before transactional validation, while all original rows are still live. */
    protected void prepareSectionInfo(@Nullable BuiltRenderSectionData info) {
    }

    private boolean applySectionInfo(RenderSection render, @Nullable BuiltRenderSectionData info, boolean recordLoadTime) {
        boolean changed = recordLoadTime ? render.setInfo(info) : render.setInfo(info, false);

        if (changed) {
            if (info instanceof MinecraftBuiltRenderSectionData<?, ?> data && !data.globalBlockEntities.isEmpty()) {
                this.sectionsWithGlobalEntities.add(render);
            } else {
                this.sectionsWithGlobalEntities.remove(render);
            }
        }

        return changed;
    }

    /**
     * @param latestBuild whether the meshes come from the most recent submission; a stale build keeps its planes
     *                    indexed but leaves the camera bookkeeping to the build still in flight
     */
    private void updateTranslucencyInfo(RenderSection render, Reference2ReferenceMap<TerrainRenderPass, BuiltSectionMeshParts> meshes, boolean latestBuild) {
        Map<TerrainRenderPass, SortState.Resortable> sortStates = new Reference2ObjectArrayMap<>();
        int highestIndex = RenderSection.NO_TRANSLUCENT_GEOMETRY;

        for (var iterator = FastutilIterators.fastIterator(meshes); iterator.hasNext(); ) {
            var entry = iterator.next();
            if(!entry.getKey().isSorted()) {
                continue;
            }

            var state = Objects.requireNonNull(entry.getValue().sortState());

            highestIndex = Math.max(highestIndex, state.debugIndex());

            // Only resortable states survive compaction; everything else is already in its final order.
            if(state.compactForStorage() instanceof SortState.Resortable resortable) {
                sortStates.put(entry.getKey(), resortable);
            }
        }

        render.setTranslucencySortStates(sortStates.isEmpty() ? Collections.emptyMap() : sortStates, highestIndex);

        if (render.isTreeSorted()) {
            ObjectArrayList<PartitionTree> trees = new ObjectArrayList<>(sortStates.size());
            for (var state : sortStates.values()) {
                trees.add((PartitionTree) state);
            }

            this.cutPlaneIndex.put(render, PartitionTree.mergeCutPlanes(trees), render.getOriginX(), render.getOriginY(), render.getOriginZ());

            // The build sorted for the camera at submission (see submitRebuildTasks). A crossing since then happened
            // before the planes were indexed, so it has to be caught here or the order stays stale until the next one.
            int ox = render.getOriginX(), oy = render.getOriginY(), oz = render.getOriginZ();
            final var treeCount = trees.size();
            final Object[] treeArray = trees.elements();
            for (int i = 0; i < treeCount; i++) {
                PartitionTree tree = (PartitionTree) treeArray[i];
                if (latestBuild && tree.crossesCutPlane(render.lastCameraX - ox, render.lastCameraY - oy, render.lastCameraZ - oz,
                        this.cameraPosition.x - ox, this.cameraPosition.y - oy, this.cameraPosition.z - oz)) {
                    this.treeTriggersThisSecond++;
                    this.scheduleTreeSort(render);
                    break;
                }
            }

            // any crossing up to now was just handled. Dynamic sections keep the submission camera so that
            // scheduleTranslucencyUpdates still sees movement made during the build.
            if (latestBuild) {
                render.lastCameraX = this.cameraPosition.x;
                render.lastCameraY = this.cameraPosition.y;
                render.lastCameraZ = this.cameraPosition.z;
            }
        } else {
            // a rebuild that is no longer tree-sorted must drop its stale planes
            this.cutPlaneIndex.remove(render);
        }
    }

    /** A failing observer must not retain later native meshes or replace the original upload failure. */
    private static void releaseResults(ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> results,
                                       @Nullable Throwable primary) {
        Throwable failure = primary;
        for (int i = 0; i < results.size(); i++) {
            var output = results.get(i).output();
            try {
                try {
                    if (output.terrainTask() != null) output.terrainTask().finish(TerrainWork.Outcome.STALE);
                    output.finishProfileTask(TaskEvent.Stage.DISCARDED_ABORTED, 0, -1);
                } finally {
                    output.delete();
                }
            } catch (RuntimeException | Error cause) {
                if (failure == null) failure = cause;
                else if (failure != cause) failure.addSuppressed(cause);
            }
        }
        if (primary == null) {
            if (failure instanceof RuntimeException runtime) throw runtime;
            if (failure instanceof Error error) throw error;
        }
    }

    private ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> collectChunkBuildResults() {
        ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> results = new ObjectArrayList<>();
        ChunkJobResult<? extends ChunkTaskOutput> result;

        try {
            while ((result = this.buildResults.poll()) != null) {
                if (result instanceof ChunkJobResult.Success<? extends ChunkTaskOutput> success) {
                    results.add(success);
                    this.jobMetricsTracker.collectMetrics(success);
                    if (success.output() instanceof ChunkSortOutput sort && sort.render.isTreeSorted()
                        && success.executionTimeNanos() >= 0) {
                        this.treeSortMetrics.collect(success.executionTimeNanos());
                    }
                } else if (result instanceof ChunkJobResult.Failure<? extends ChunkTaskOutput> failure) {
                    failure.abort();
                } else {
                    throw new AssertionError();
                }
            }
        } catch (RuntimeException | Error failure) {
            releaseResults(results, failure);
            throw failure;
        }

        return results;
    }

    private void submitRebuildTasks(ChunkJobCollector collector, ChunkUpdateType type) {
        var queue = this.getCurrentRenderListManager().getRebuildLists().byUpdateType().get(type);

        int frame = this.getCurrentRenderListManager().getLastUpdatedFrame();

        int cameraX = (int) Math.floor(this.cameraPosition.x);
        int cameraY = (int) Math.floor(this.cameraPosition.y);
        int cameraZ = (int) Math.floor(this.cameraPosition.z);

        while (!queue.isEmpty() && collector.canOffer()) {
            RenderSection section = queue.dequeue();

            if (section.isDisposed()) {
                continue;
            }

            // The pending update type may have changed since this entry was queued. Cases:
            //   - A SORT was promoted to REBUILD (e.g. a block changed while a sort was pending):
            //     the section remains in the SORT queue but pendingUpdate is now REBUILD, so the
            //     SORT pass skips it and the REBUILD pass picks it up correctly.
            //   - The type was cleared by a prior pass in the same frame.
            //   - The type was set to null after the async BFS generated the list (authoritative
            //     guard against double submissions from a stale buildCancellationToken read).
            if (section.getPendingUpdate() != type) {
                continue;
            }

            ChunkBuilderTask<? extends ChunkTaskOutput> task = type.isSort() ? this.createSortTask(section, frame) : this.createRebuildTask(section, frame);

            if (task == null && type.isSort()) {
                // Ignore sorts that became invalid
                section.setPendingUpdate(null);
                continue;
            }

            if (task != null) {
                // Prioritize by distance so sections that only became reachable (and thus schedulable) after their
                // neighbors were built still run ahead of farther sections that were queued in earlier frames.
                long priority = (long) section.getSquaredDistanceFromBlockCenter(cameraX, cameraY, cameraZ);
                var job = this.builder.scheduleTask(task, type.isImportant(), priority, collector::onJobFinished);
                collector.addSubmittedJob(job);

                section.setBuildCancellationToken(job);

                if (!type.isSort()) {
                    // Prevent further sorts from being performed on this section
                    section.clearTranslucencySortStates();

                    // the meshing task sorts its translucent geometry for this camera
                    section.lastCameraX = this.cameraPosition.x;
                    section.lastCameraY = this.cameraPosition.y;
                    section.lastCameraZ = this.cameraPosition.z;
                }
            } else {
                var result = new ChunkJobResult.Success<>(new ChunkBuildOutput(section, RenderSection.EMPTY_DATA, Reference2ReferenceMaps.emptyMap(), frame), -1);
                this.buildResults.add(result);

                section.setBuildCancellationToken(null);
            }

            section.setLastSubmittedFrame(frame);
            if (!type.isSort()) {
                section.setLastSubmittedBuildFrame(frame);
            }
            section.setPendingUpdate(null);
        }
    }

    protected abstract @Nullable ChunkBuilderTask<ChunkBuildOutput> createRebuildTask(RenderSection render, int frame);

    public ChunkBuilderSortTask createSortTask(RenderSection render, int frame) {
        if(render.getTranslucencySortStates().isEmpty())
            return null;
        return new ChunkBuilderSortTask(render, cameraPosition.x, cameraPosition.y, cameraPosition.z, frame, render.getTranslucencySortStates(), this.renderPassConfiguration);
    }

    public void markGraphDirty() {
        if (this.shadowRenderListManager != null) {
            this.shadowRenderListManager.setNeedsUpdate(true);
        }
        this.renderListManager.setNeedsUpdate(true);
    }

    public void finishAllGraphUpdates() {
        this.renderListManager.finishPreviousGraphUpdate();
        if (this.shadowRenderListManager != null) {
            this.shadowRenderListManager.finishPreviousGraphUpdate();
        }
    }

    /**
     * Whether {@link #update} must run in the current pass. In the terrain pass this is also true when the shadow
     * pass already ran the terrain search this frame, so that {@link #update} can consume that state.
     */
    public boolean needsUpdate() {
        if (this.isInShadowPass()) {
            return this.shadowRenderListManager.isNeedsUpdate();
        }
        return this.renderListManager.isNeedsUpdate() || this.shadowPassRanThisFrame;
    }

    public ChunkBuilder getBuilder() {
        return this.builder;
    }

    public void destroy() {
        GLSMPerfDebugHooks.removeStatsProvider(this.perfStatsProvider);

        if (this.terrain != null) {
            // A failed worker may surface here for the first time. Drain the other owners before propagating it.
            try (var cleanup = new TerrainCleanup()) {
                cleanup.run(this.renderListManager::finishPreviousGraphUpdate);
                if (this.shadowRenderListManager != null) cleanup.run(this.shadowRenderListManager::finishPreviousGraphUpdate);
                cleanup.run(this.terrain::beginShutdown);
                cleanup.run(this.builder::shutdown);
                cleanup.run(this::releaseDeferredResources);
                cleanup.run(this.terrain::completeAbandoned);
                cleanup.run(this::discardTerrainResults);
                cleanup.run(this.renderListManager::destroy);
                if (this.shadowRenderListManager != null) cleanup.run(this.shadowRenderListManager::destroy);
                cleanup.run(this.sectionGraph::destroy);
                cleanup.run(this::deleteRendererResources);
                cleanup.run(this.terrain.pipeline::close);
            }
            return;
        }
        this.finishAllGraphUpdates();
        this.builder.shutdown();

        var results = this.collectChunkBuildResults();
        final var resultCount = results.size();
        final Object[] resultArray = results.elements();
        for (int i = 0; i < resultCount; i++) {
            ChunkJobResult.Success<? extends ChunkTaskOutput> result = (ChunkJobResult.Success<? extends ChunkTaskOutput>) resultArray[i];
            result.output().finishProfileTask(TaskEvent.Stage.DISCARDED_SHUTDOWN, 0, -1);
            result.output().delete();
        }
        this.destroyRenderer();
    }

    private void discardTerrainResults() {
        Throwable failure = null;
        for (var result = this.buildResults.poll(); result != null; result = this.buildResults.poll()) {
            try {
                if (result instanceof ChunkJobResult.Failure<?> failed) {
                    failed.abort();
                } else if (result instanceof ChunkJobResult.Success<? extends ChunkTaskOutput> success) {
                    var output = success.output();
                    try {
                        if (output.terrainTask() != null) output.terrainTask().finish(TerrainWork.Outcome.SHUTDOWN);
                        output.finishProfileTask(TaskEvent.Stage.DISCARDED_SHUTDOWN, 0, -1);
                    } finally {
                        output.delete();
                    }
                }
            } catch (RuntimeException | Error cause) {
                if (failure == null) failure = cause;
                else if (failure != cause) failure.addSuppressed(cause);
            }
        }
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }

    private void destroyRenderer() {
        this.renderListManager.destroy();
        if (this.shadowRenderListManager != null) {
            this.shadowRenderListManager.destroy();
        }
        this.sectionGraph.destroy();
        this.deleteRendererResources();
    }

    private void deleteRendererResources() {
        try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
            try (TerrainScope renderer = () -> this.chunkRenderer.delete(commandList)) {
                this.regions.delete(commandList);
            }
        } finally {
            this.sectionsWithGlobalEntities.clear();
        }
    }

    /** Give queued captures back to their pools after workers stop and before the client policy closes. */
    protected void releaseDeferredResources() {
    }

    public int getTotalSections() {
        return this.sectionByPosition.size();
    }

    public int getVisibleChunkCount() {
        var sections = 0;
        var iterator = this.getCurrentRenderListManager().getRenderLists().iterator();

        while (iterator.hasNext()) {
            var renderList = iterator.next();
            sections += renderList.getSectionsWithGeometryCount();
        }

        return sections;
    }

    public final void scheduleAsyncTask(Runnable runnable) {
        if (Thread.currentThread() == this.renderThread) {
            // Run immediately, otherwise the thread may deadlock waiting for itself
            runnable.run();
        } else {
            asyncSubmittedTasks.add(runnable);
        }
    }

    /**
     * Removes a task queued by {@link #scheduleAsyncTask(Runnable)} before it ran. Tasks are matched by
     * reference, so a producer that hands the same task instance to the queue repeatedly can withdraw
     * all of its pending entries at once.
     */
    public final void cancelAsyncTask(Runnable runnable) {
        this.asyncSubmittedTasks.removeIf(task -> task == runnable);
    }

    /**
     * {@return the queue finished chunk build results are delivered to}, which the deferred meshing
     * scheduler writes its deferred finishes into as well
     */
    public ConcurrentLinkedDeque<ChunkJobResult<? extends ChunkTaskOutput>> getBuildResults() {
        return this.buildResults;
    }

    private void scheduleRebuildOffThread(int x, int y, int z, boolean important) {
        scheduleAsyncTask(() -> this.scheduleSectionForRebuild(x, y, z, important));
    }

    public final void scheduleRebuild(int x, int y, int z, boolean important) {
        if (Thread.currentThread() != renderThread) {
            this.scheduleRebuildOffThread(x, y, z, important);
            return;
        }

        this.scheduleSectionForRebuild(x, y, z, important);
    }

    protected void invalidateCachedSectionData(int x, int y, int z) {

    }

    /** Queues a render-only rebuild after the current mesh finishes, without invalidating static chunk data. */
    public final boolean scheduleRenderOnlyRebuild(int x, int y, int z) {
        if (Thread.currentThread() != this.renderThread) {
            throw new IllegalStateException("Render-only rebuilds must be requested on the render thread");
        }
        RenderSection section = this.getRenderSection(x, y, z);
        if (section == null) return true;
        if (section.getBuildCancellationToken() != null) return false;
        if (this.terrain != null) this.terrain.dirty(section, false, true);
        this.enqueueRebuild(section, ChunkUpdateType.REBUILD, false);
        return true;
    }

    protected void scheduleSectionForRebuild(int x, int y, int z, boolean important) {
        if (this.terrain != null) {
            var section = this.getRenderSection(x, y, z);
            if (section != null && !this.terrain.pipeline.needsRebuild(section, important)) return;
        }
        this.forceSectionRebuild(x, y, z, important);
    }

    /** Explicit requests and retries may need a new mesh even if the world input did not change. */
    protected final void forceSectionRebuild(int x, int y, int z, boolean important) {
        this.invalidateCachedSectionData(x, y, z);
        RenderSection section = this.getRenderSection(x, y, z);

        if (section != null) {
            if (this.terrain != null) this.terrain.dirty(section, important, false);
            boolean cancelledInFlightBuild = false;
            var inFlightBuild = section.getBuildCancellationToken();
            if (inFlightBuild != null) {
                // A newer block/light update must not wait for an older mesh that may already contain stale data.
                inFlightBuild.setCancelled();
                section.setBuildCancellationToken(null);
                cancelledInFlightBuild = true;
            }

            ChunkUpdateType pendingUpdate;

            if (allowImportantRebuilds() && (important || this.shouldPrioritizeRebuild(section))) {
                pendingUpdate = ChunkUpdateType.IMPORTANT_REBUILD;
            } else {
                pendingUpdate = ChunkUpdateType.REBUILD;
            }

            this.enqueueRebuild(section, pendingUpdate, cancelledInFlightBuild);
        }
    }

    private void enqueueRebuild(RenderSection section, ChunkUpdateType update, boolean wasCancelled) {
        if (section.requestUpdate(update) || wasCancelled) {
            if (section.getPendingUpdate().isImportant() ||
                    (!this.getCurrentRenderListManager().isNeedsUpdate() &&
                        this.sectionsRequestingUpdate.size() < this.builder.getSchedulingBudget())) {
                this.sectionsRequestingUpdate.add(section);
            } else {
                this.markGraphDirty();
            }
        }
    }

    public void scheduleRebuildAll() {
        for (var section : this.sectionByPosition.values()) {
            if (this.terrain != null && this.terrain.pipeline.deferEmpty(section)
                || !this.isSectionVisuallyEmpty(section.getChunkX(), section.getChunkY(), section.getChunkZ())) {
                if (this.terrain != null) this.terrain.dirty(section, false, false);
                this.invalidateCachedSectionData(section.getChunkX(), section.getChunkY(), section.getChunkZ());
                var inFlightBuild = section.getBuildCancellationToken();
                if (inFlightBuild != null) {
                    inFlightBuild.setCancelled();
                    section.setBuildCancellationToken(null);
                }
                section.requestUpdate(ChunkUpdateType.REBUILD);
            }
        }
        this.markGraphDirty();
    }

    private static final float NEARBY_REBUILD_DISTANCE = MathUtil.square(16.0f);

    private boolean shouldPrioritizeRebuild(RenderSection section) {
        return this.cameraBlockPosition != null && section.getSquaredDistanceFromBlockCenter(this.cameraBlockPosition.x(), this.cameraBlockPosition.y(), this.cameraBlockPosition.z()) < NEARBY_REBUILD_DISTANCE;
    }

    /**
     * {@return true if rebuilds of chunks near the player should block the main thread, reduces flickering but will
     * potentially cause lag spikes}
     */
    protected boolean allowImportantRebuilds() {
        return false;
    }

    private float getEffectiveRenderDistance(@Nullable Matrix4fc projectionMatrix) {
        var color = this.getFogService().getFogColor();
        var alpha = color[3];
        var distance = this.getFogService().getFogCutoff();
        var shape = this.getFogService().getFogShapeIndex();

        var renderDistance = this.getRenderDistance();

        // The fog must be fully opaque in order to skip rendering of chunks behind it
        if (Math.abs(alpha - 1.0f) >= 1.0E-5F) {
            return renderDistance;
        }

        if (shape == FogService.FOG_SHAPE_PLANAR) {
            // The cullers measure the cylindrical distance max(|xz|, |y|) from the camera, which for spherical and
            // cylindrical fog is never larger than the distance the shader fogs by, so the cutoff can be used
            // as-is. Planar fog instead measures depth along the view axis, which is *smaller* than that distance,
            // so the cutoff has to be scaled up to the worst case before the cullers can use it.
            var secant = getMaximumFrustumSecant(projectionMatrix);

            if (secant == 0.0f) {
                // Not a projection we can bound the view cone of; assume fog can hide nothing.
                return renderDistance;
            }

            distance *= secant;
        }

        return Math.min(renderDistance, distance + 0.5f);
    }

    /**
     * Computes the largest factor by which a point inside the view frustum can be farther from the camera than its
     * depth along the view axis.
     *
     * <p>Computing from the projection rather than from the game's setting keeps this correct
     * under dynamic FOV, spyglasses, aspect ratio changes, temporal jitter, and any mod which alters the
     * projection.</p>
     */
    private static float getMaximumFrustumSecant(@Nullable Matrix4fc projectionMatrix) {
        if (projectionMatrix == null) {
            return 0.0f;
        }

        // A perspective projection divides by -z (m23 = -1 before any scaling). An orthographic one (used by the
        // shadow pass) leaves w untouched, has no apex, and therefore no bounded view cone.
        float w = Math.abs(projectionMatrix.m23());

        if (w == 0.0f) {
            return 0.0f;
        }

        float tanX = (w + Math.abs(projectionMatrix.m20())) / Math.abs(projectionMatrix.m00());
        float tanY = (w + Math.abs(projectionMatrix.m21())) / Math.abs(projectionMatrix.m11());

        float secant = (float) Math.sqrt(1.0 + (tanX * tanX) + (tanY * tanY));

        // Rejects a degenerate projection (a zero or NaN term anywhere above lands here) rather than letting it
        // poison the search distance.
        if (!(secant >= 1.0f) || !Float.isFinite(secant)) {
            return 0.0f;
        }

        return secant;
    }

    private float getRenderDistance() {
        return this.renderDistance * 16.0f;
    }

    final RenderSection getRenderSection(int x, int y, int z) {
        RenderSection section = this.sectionByPosition.get(PositionUtil.packSection(x, y, z));
        return section != null && section.getChunkY() == y ? section : null;
    }

    public Collection<RenderSection> getAllRenderSections() {
        return Collections.unmodifiableCollection(this.sectionByPosition.values());
    }

    private Object2LongMap<TerrainRenderPass> computeRenderPassTimingsMap() {
        Object2LongOpenHashMap<TerrainRenderPass> map = new Object2LongOpenHashMap<>();
        this.renderPassConfiguration.getAllKnownRenderPasses().forEach(pass -> {
            var timing = GpuTimings.latest(gpuStage(pass), pass.name());
            if (timing != null) map.put(pass, timing.gpuNanos());
        });
        return map;
    }

    private static GpuStage gpuStage(TerrainRenderPass pass) {
        return switch (pass.semantic()) {
            case SOLID -> GpuStage.TERRAIN_SOLID;
            case CUTOUT -> GpuStage.TERRAIN_CUTOUT;
            case TRANSLUCENT -> GpuStage.TERRAIN_TRANSLUCENT;
            case WATER -> GpuStage.TERRAIN_WATER;
        };
    }

    protected final Supplier<Object2LongMap<TerrainRenderPass>> renderPassTimingsDebounced = new ExpiringSupplier<>(this::computeRenderPassTimingsMap, 1, TimeUnit.SECONDS);

    /**
     * Device memory held by the terrain arenas of every loaded region. The single instance owned by the manager is
     * rewritten on each stats call.
     */
    public static final class DeviceMemoryStats {
        /** Geometry bytes in use and allocated on the device. */
        public long deviceUsed, deviceAllocated;
        /** Index bytes in use and allocated on the device. */
        public long indexUsed, indexAllocated;
        /** Number of regions currently holding device resources. */
        public int bufferCount;
    }

    private final DeviceMemoryStats deviceMemoryStats = new DeviceMemoryStats();

    public DeviceMemoryStats getDeviceMemoryStats() {
        var stats = this.deviceMemoryStats;
        stats.deviceUsed = 0;
        stats.deviceAllocated = 0;
        stats.indexUsed = 0;
        stats.indexAllocated = 0;
        stats.bufferCount = 0;

        for (var region : this.regions.getLoadedRegions()) {
            var resources = region.getResources();

            if (resources == null) {
                continue;
            }

            for (int i = 0; i < resources.getGeometryPageCount(); i++) {
                var buffer = resources.getGeometryPage(i).getArena();
                stats.deviceUsed += buffer.getDeviceUsedMemoryL();
                stats.deviceAllocated += buffer.getDeviceAllocatedMemoryL();
                stats.bufferCount++;
            }

            var indexBuffer = resources.getIndexArena();

            if (indexBuffer != null) {
                stats.indexUsed += indexBuffer.getDeviceUsedMemoryL();
                stats.indexAllocated += indexBuffer.getDeviceAllocatedMemoryL();
            }

        }

        return stats;
    }

    public Collection<String> getDebugStrings() {
        List<String> list = new ObjectArrayList<>();

        var mem = this.getDeviceMemoryStats();

        list.add(String.format("G: %d/%d, I: %d/%d MiB (%d buffers)", MathUtil.toMib(mem.deviceUsed), MathUtil.toMib(mem.deviceAllocated), MathUtil.toMib(mem.indexUsed), MathUtil.toMib(mem.indexAllocated), mem.bufferCount));
        list.add(String.format("Transfer Queue: %s", this.regions.getStagingBuffer().toString()));

        var rebuildLists = this.getCurrentRenderListManager().getRebuildLists();

        list.add(String.format("Chunk Queues: U=%02d (P0=%03d | P1=%03d | P2=%03d) S=%03d/%03d",
                this.buildResults.size(),
                rebuildLists.getUpdateCount(ChunkUpdateType.IMPORTANT_REBUILD),
                rebuildLists.getUpdateCount(ChunkUpdateType.REBUILD),
                rebuildLists.getUpdateCount(ChunkUpdateType.INITIAL_BUILD),
                rebuildLists.getUpdateCount(ChunkUpdateType.IMPORTANT_SORT),
                rebuildLists.getUpdateCount(ChunkUpdateType.SORT)
        ));

        var debugStats = renderListManager.getDebugStatistics();

        record RenderPassCount(TerrainRenderPass pass, int count) {
        }
        var renderPassCounts = debugStats.renderPassCounts();
        ObjectArrayList<RenderPassCount> counts = new ObjectArrayList<>(renderPassCounts.size());
        for (var iterator = FastutilIterators.fastIterator(renderPassCounts); iterator.hasNext(); ) {
            var entry = iterator.next();
            counts.add(new RenderPassCount(entry.getKey(), entry.getIntValue()));
        }
        counts.sort(Comparator.comparingInt(entry -> -entry.count()));

        var timingMap = renderPassTimingsDebounced.get();

        final var entryCount = counts.size();
        final Object[] entryArray = counts.elements();
        for (int i = 0; i < entryCount; i++) {
            RenderPassCount entry = (RenderPassCount) entryArray[i];
            var duration = timingMap.getLong(entry.pass());
            String time;
            if (duration == 0) {
                time = "?? ms";
            } else {
                time = TimeUtil.stringifyTime(duration, TimeUnit.NANOSECONDS);
            }

            list.add(entry.pass().name() + " - " + entry.count() + " sections, " + time);
        }

        if (renderListManager.getRenderLists().getPasses().stream().anyMatch(TerrainRenderPass::isSorted)) {
            list.add(debugStats.getSortingString());
            list.add(String.format("Tree Sort: %d planes, %d trig/s, %d sorts/s, %s avg",
                    this.cutPlaneIndex.planeCount(), this.treeTriggersLastSecond,
                    this.treeSortMetrics.getObservationsInLastTimeInterval(),
                    TimeUtil.stringifyTime((long) this.treeSortMetrics.getAverageNanos(0), TimeUnit.NANOSECONDS)));
        }

        return list;
    }

    private RenderListManager getCurrentRenderListManager() {
        return isInShadowPass() ? this.shadowRenderListManager : this.renderListManager;
    }

    public SortedRenderLists getRenderLists() {
        return this.getCurrentRenderListManager().getRenderLists();
    }

    public boolean isSectionBuilt(int x, int y, int z) {
        var section = this.getRenderSection(x, y, z);
        return section != null && section.isBuilt();
    }

    public void onChunkAdded(int x, int z) {
        this.sectionColumns.load(x, z);
    }

    public void onChunkRemoved(int x, int z) {
        this.sectionColumns.unload(x, z);
    }

    /** Half-open bounds for section updates in the current render window. */
    public SectionRange activeSections() {
        return this.sectionColumns.range();
    }

    public void toggleRenderingForTerrainPass(TerrainRenderPass pass) {
        if(this.disabledRenderPasses.contains(pass)) {
            this.disabledRenderPasses.remove(pass);
        } else {
            this.disabledRenderPasses.add(pass);
        }
    }

    public final Collection<RenderSection> getSectionsWithGlobalEntities() {
        return ReferenceSets.unmodifiable(this.sectionsWithGlobalEntities);
    }

    public String getTickerDebugString() {
        return this.getCurrentRenderListManager().getTickerDebugString();
    }

    private Map<String, Number> collectPerfStats() {
        Map<String, Number> metrics = new LinkedHashMap<>();
        this.collectJobStats(metrics, "build", ChunkBuildOutput.class);
        this.collectJobStats(metrics, "sort", ChunkSortOutput.class);
        metrics.put("chunk.scheduler.targetInFlight", this.builder.getTargetQueueSize());
        metrics.put("chunk.scheduler.sortsPerMesh", this.builder.getSortsPerMesh());
        metrics.put("chunk.scheduler.frameNanos", this.builder.getFrameTimeEmaNanos());
        metrics.put("chunk.scheduler.queued", this.builder.getScheduledJobCount());
        metrics.put("chunk.scheduler.busy", this.builder.getBusyThreadCount());
        metrics.put("chunk.scheduler.workers", this.builder.getTotalThreadCount());
        if (AbstractRasterizer.STATS) this.collectRasterStats(metrics);
        return metrics;
    }

    private void collectJobStats(Map<String, Number> metrics, String name, Class<? extends ChunkTaskOutput> outputType) {
        double nanos = this.jobMetricsTracker.getAverageExecutionNanos(outputType, Double.NaN);
        var data = this.jobMetricsTracker.getMetrics().get(outputType);
        metrics.put("chunk.scheduler." + name + ".executionNanosAvailable", Double.isNaN(nanos) ? 0 : 1);
        if (!Double.isNaN(nanos)) metrics.put("chunk.scheduler." + name + ".executionNanos", nanos);
        metrics.put("chunk.scheduler." + name + ".observations", data != null ? data.getObservationsInLastTimeInterval() : 0);
    }

    private void collectRasterStats(Map<String, Number> metrics) {
        var diff = this.rasterStatsDiffer.diff(RasterOccluder.STAT_SECTIONS, RasterOccluder.STAT_OCCLUDED_SECTIONS,
            RasterOccluder.STAT_TEST_NANOS, RasterOccluder.STAT_OCCLUDE_NANOS);
        metrics.put("chunk.raster.testedSections", diff.testedSections());
        metrics.put("chunk.raster.occludedSections", diff.occludedSections());
        if (!Double.isNaN(diff.occludedFraction())) metrics.put("chunk.raster.occludedFraction", diff.occludedFraction());
        if (!Double.isNaN(diff.testMicrosPerSection())) metrics.put("chunk.raster.testMicrosPerSection", diff.testMicrosPerSection());
        if (!Double.isNaN(diff.occludeMicrosPerSection())) metrics.put("chunk.raster.occludeMicrosPerSection", diff.occludeMicrosPerSection());
        metrics.put("chunk.raster.backtracks", this.renderListManager.rasterBacktrackCount());
    }
}
