package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import dhj.embeddedt.embeddium.impl.render.chunk.map.ChunkTracker;
import dhj.embeddedt.embeddium.impl.render.chunk.map.ChunkTrackerHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives the two terrain passes of one frame through a real {@link RenderSectionManager} and a real
 * {@link SimpleWorldRenderer}: the shadow pass uploads the build results it waited on before it submits its
 * searches, and the terrain pass only uploads again when it waited on rebuilds the shadow pass could not have seen.
 *
 * <p>The section manager runs with no worker threads, so every job the manager submits is executed inline by
 * {@code awaitCompletion}/{@code tick} on the calling thread. That keeps the dispatches and uploads of one pass
 * deterministic while the scheduling decisions under test stay the production ones.</p>
 */
class ShadowPassUploadSchedulingGLTest extends GLStateManagerIntegrationFixture {
    private static final int RENDER_DISTANCE = 8;
    private static final int MAX_SECTION = 16;

    private static final Viewport PLAYER_VIEWPORT = viewport();
    private static final Viewport SHADOW_VIEWPORT = viewport();
    private static final Viewport CAMERA_SECTION_VIEWPORT = new Viewport(
            (minX, minY, minZ, maxX, maxY, maxZ) -> minX < 0, new Vector3d(0.5, 70.0, 0.5));

    private static final RenderPassConfiguration<Object> CONFIGURATION = configuration();
    private static final FogService FOG_SERVICE = new TestFogService();

    private TestWorld world;
    private TestWorldRenderer renderer;

    @BeforeEach
    void setUp() {
        RenderDevice.INSTANCE.makeActive();
        this.world = new TestWorld();
        this.renderer = new TestWorldRenderer();
        this.renderer.setWorld(this.world);
    }

    @AfterEach
    void tearDown() {
        try {
            if (this.renderer != null) {
                this.renderer.setWorld(null);
            }
        } finally {
            RenderDevice.INSTANCE.makeInactive();
        }
    }

    /**
     * The shadow pass renders its terrain before the player's pass, so a build result left in the queue would only
     * be uploaded after the shadow search has already read the section. Uploading first means the search sees it.
     */
    @Test
    void shadowPassUploadsBuildResultsBeforeSubmittingItsSearches() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();

        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 1, false);

        assertEquals(List.of("updateChunks", "upload", "updateForShadowPass"), manager.events,
                "the shadow pass schedules, uploads and only then searches");
    }

    /**
     * The rebuild the shadow pass dispatches lands in the queue during its own scheduling step; only its upload
     * applies the result, so without one the section stays unbuilt until the player's pass.
     */
    @Test
    void shadowPassAppliesTheBuildResultsItDispatched() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();
        manager.onSectionAdded(0, 4, 0);
        manager.scheduleRebuild(0, 4, 0, false);

        // The search of the first pass collects the rebuild into the shadow lists; the second pass dispatches it.
        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 1, false);
        assertFalse(manager.isSectionBuilt(0, 4, 0), "the queued rebuild is not built yet");

        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 2, false);

        assertTrue(manager.isSectionBuilt(0, 4, 0), "the shadow pass uploads the rebuild it dispatched");
    }

    /**
     * The shadow pass already drained the build queue in this frame, so a second drain in the terrain pass would only
     * join the searches the shadow pass submitted.
     */
    @Test
    void terrainPassDoesNotUploadAgainAfterTheShadowPass() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();

        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 1, false);
        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, false);

        assertEquals(List.of("updateChunks", "upload", "updateForShadowPass", "updateChunks", "update"), manager.events,
                "only the shadow pass of this frame uploads");
    }

    /**
     * The rebuilds the terrain pass waits on reach the queue only after the shadow pass uploaded, so skipping the
     * upload here would leave the sections unbuilt until the next frame.
     */
    @Test
    void terrainPassUploadsWhenItWaitedOnBlockingRebuilds() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();
        manager.onSectionAdded(0, 4, 0);

        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 1, false);
        manager.scheduleRebuild(0, 4, 0, false);

        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, true);

        // The first update consumes the shadow search. The upload changed visibility, so the
        // immediate view must publish a fresh search before capture, without ticking the budget twice.
        assertEquals(List.of("updateChunks", "upload", "updateForShadowPass", "updateChunks", "upload", "update",
                "upload", "update"), manager.events);
        assertFalse(manager.terrainLists().isNeedsUpdate(), "capture must not leave the new visibility for the next view");
        assertTrue(manager.isSectionBuilt(0, 4, 0), "the rebuild the terrain pass waited on is applied");
        assertFalse(manager.hasBlockingResultsPending(), "the upload clears the pending blocking results");
    }

    @Test
    void aCompletedMeshWaitsUntilAllComparisonViewsAndShadowsHaveDrawn() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();
        manager.onSectionAdded(0, 4, 0);
        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, false);
        manager.updateChunks(true);
        assertTrue(manager.hasBlockingResultsPending());

        this.renderer.deferUpdates = true;
        this.renderer.auxiliaryView = true;
        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 2, false, true);
        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 3, false, false);
        this.renderer.auxiliaryView = false;
        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 4, false);
        assertTrue(manager.shadowLists().getLastUpdatedFrame() > 0);
        assertFalse(manager.isSectionBuilt(0, 4, 0));
        assertTrue(manager.hasBlockingResultsPending());

        this.renderer.deferUpdates = false;
        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 5, false, false);
        assertTrue(manager.isSectionBuilt(0, 4, 0));
        assertFalse(manager.hasBlockingResultsPending());
    }

    @Test
    void comparisonPublishesEachViewsTerrainAndRestoresShadowVisibility() {
        var manager = this.prepareOccludedSections();
        var camera = cameraState(64.0f);
        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, CAMERA_SECTION_VIEWPORT, camera, 2, false);
        manager.finishAllGraphUpdates();
        assertFalse(manager.shadowLists().isSectionVisible(2, 4, 0));

        this.renderer.deferUpdates = true;
        this.renderer.auxiliaryView = true;
        manager.occlusionCulling = true;
        this.renderer.setupTerrain(PLAYER_VIEWPORT, camera, 3, false, false);
        assertEquals(2, manager.getVisibleChunkCount(), "the opaque section hides the terrain behind it");
        this.renderer.setupTerrain(CAMERA_SECTION_VIEWPORT, camera, 4, false, false);
        assertEquals(1, manager.getVisibleChunkCount(), "the second auxiliary view uses its own frustum");

        this.renderer.auxiliaryView = false;
        manager.occlusionCulling = false;
        this.renderer.setupTerrain(PLAYER_VIEWPORT, camera, 5, false, false);
        assertEquals(3, manager.getVisibleChunkCount(), "the display view sees the section behind the opaque one");
        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(8.0f), 5, false);
        assertTrue(manager.shadowLists().isSectionVisible(2, 4, 0), "the first display shadow search is published");

        this.renderer.deferUpdates = false;
        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, CAMERA_SECTION_VIEWPORT, cameraState(8.0f), 6, false);
        assertTrue(manager.shadowLists().isSectionVisible(2, 4, 0), "ordinary shadow searches stay asynchronous");
        manager.finishAllGraphUpdates();
        assertFalse(manager.shadowLists().isSectionVisible(2, 4, 0), "the queued search uses the new shadow frustum");
    }

    @Test
    void warmupDisplayPublishesItsOwnVisibilityWithChunkUpdatesEnabled() {
        var manager = this.prepareOccludedSections();
        var camera = cameraState(64.0f);
        this.renderer.deferUpdates = true;
        this.renderer.auxiliaryView = true;
        manager.occlusionCulling = true;
        this.renderer.setupTerrain(PLAYER_VIEWPORT, camera, 2, false, false);
        assertFalse(manager.isSectionVisible(2, 4, 0));

        this.renderer.deferUpdates = false;
        this.renderer.auxiliaryView = false;
        manager.occlusionCulling = false;
        this.renderer.setupTerrain(PLAYER_VIEWPORT, camera, 3, false, false);
        assertTrue(manager.isSectionVisible(2, 4, 0), "warmup must publish the normal list before drawing");
    }

    @Test
    void shadowSetupRestoresBothListsAfterAnInterruptedAuxiliarySearch() {
        var manager = this.prepareOccludedSections();
        var camera = cameraState(64.0f);
        this.renderer.deferUpdates = true;
        this.renderer.auxiliaryView = true;
        manager.occlusionCulling = true;
        var failure = new IllegalStateException("Interrupted auxiliary terrain setup");
        manager.failureAfterTerrainSearch = failure;
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> this.renderer.setupTerrain(PLAYER_VIEWPORT, camera, 2, false, false)));

        manager.failureAfterTerrainSearch = null;
        this.renderer.deferUpdates = false;
        this.renderer.auxiliaryView = false;
        manager.occlusionCulling = false;
        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, camera, 3, false);
        assertTrue(manager.terrainLists().isSectionVisible(2, 4, 0));
        assertTrue(manager.shadowLists().isSectionVisible(2, 4, 0));
        this.renderer.setupTerrain(PLAYER_VIEWPORT, camera, 3, false, false);
        assertTrue(manager.isSectionVisible(2, 4, 0));
    }

    @Test
    void immediateTerrainBuildsSectionsDiscoveredByTheCurrentView() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();
        manager.onSectionAdded(0, 4, 0);

        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, true);

        assertTrue(manager.isSectionBuilt(0, 4, 0), "the first captured view cannot borrow the next frame");
        assertFalse(manager.hasBlockingResultsPending());
    }

    @Test
    void immediateTerrainDrainsOverflowButNormalFramesCanDeferIt() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) manager.onSectionAdded(x, 4, z);
        }

        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, false);
        assertFalse(manager.isSectionBuilt(0, 4, 0));
        assertTrue(manager.terrainLists().getRebuildLists().hasAdditionalUpdates());

        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 2, false, true);
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) assertTrue(manager.isSectionBuilt(x, 4, z));
        }
        assertFalse(manager.terrainLists().getRebuildLists().hasAdditionalUpdates());
        assertFalse(manager.hasBlockingResultsPending());
    }

    /**
     * The default hook keeps the shadow pass searching every frame, which is what the unshaded path expects.
     */
    @Test
    void shadowSearchIsSubmittedByDefault() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();

        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(64.0f), 1, false);

        assertEquals(1, manager.shadowLists().getLastUpdatedFrame(), "the default hook submits the shadow search");
    }

    /**
     * A subclass that knows its viewport did not move gates the search off; the shadow lists must then keep the
     * lists of the previous pass while the terrain search of the same pass keeps running.
     */
    @Test
    void canSubmitShadowGraphSearchGatesTheShadowSearch() {
        try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
            GatedRenderSectionManager manager = new GatedRenderSectionManager(commandList);

            try {
                manager.updateForShadowPass(PLAYER_VIEWPORT, SHADOW_VIEWPORT, 1, false);
                manager.markGraphDirty();
                manager.updateForShadowPass(PLAYER_VIEWPORT, SHADOW_VIEWPORT, 2, false);

                assertEquals(2, manager.terrainLists().getLastUpdatedFrame(), "the terrain search still runs");
                assertEquals(0, manager.shadowLists().getLastUpdatedFrame(), "the gated shadow search is not submitted");
                assertTrue(manager.shadowLists().isNeedsUpdate(), "the gated shadow lists stay pending for the next pass");
            } finally {
                manager.destroy();
            }
        }
    }

    /**
     * The shadow pass renders with its own fog, so the camera state it was handed differs from the player pass's state
     * in the fog cutoff alone. The player pass must not read that as camera movement and dirty the graph the shadow
     * pass searched for this frame.
     */
    @Test
    void terrainPassReusesTheShadowPassCameraState() {
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();

        this.renderer.setupShadowTerrain(PLAYER_VIEWPORT, SHADOW_VIEWPORT, cameraState(8.0f), 1, false);
        assertFalse(manager.terrainLists().isNeedsUpdate(), "the shadow pass searched for this frame");

        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, false);

        assertFalse(manager.terrainLists().isNeedsUpdate(),
                "a fog-only camera difference must not dirty the graph the shadow pass already searched");
        assertFalse(manager.didShadowPassRunThisFrame(), "the terrain pass consumes the shadow pass of this frame");
    }

    @Test
    void sharedRendererPublishesFrustumModeChangesBeforeDrawing() {
        this.useAsyncSearches();
        RecordingRenderSectionManager manager = this.renderer.getRenderSectionManager();
        manager.buildTestGeometry = true;
        manager.onSectionAdded(0, 4, 0);
        manager.onSectionAdded(1, 4, 0);

        Viewport bounded = CAMERA_SECTION_VIEWPORT;
        Viewport unbounded = bounded.withTerrainFrustumCullingDisabled();
        this.renderer.setupTerrain(unbounded, cameraState(64), 1, false, true);
        assertEquals(2, manager.getVisibleChunkCount());

        this.renderer.setupShadowTerrain(unbounded, SHADOW_VIEWPORT, cameraState(64), 2, false);
        this.renderer.setupTerrain(bounded, cameraState(64), 2, false, false);
        assertEquals(1, manager.getVisibleChunkCount(), "a child view draws the bounded list immediately");

        this.renderer.setupShadowTerrain(unbounded, SHADOW_VIEWPORT, cameraState(64), 3, false);
        assertEquals(1, manager.getVisibleChunkCount(), "the new list is still queued for publication");
        this.renderer.setupTerrain(unbounded, cameraState(64), 3, false, false);
        assertEquals(2, manager.getVisibleChunkCount(), "the main view publishes the search submitted by shadows");

        int publishedFrame = manager.terrainLists().getLastUpdatedFrame();
        manager.markGraphDirty();
        this.renderer.setupTerrain(unbounded, cameraState(64), 4, false, false);
        assertEquals(publishedFrame, manager.terrainLists().getLastUpdatedFrame(), "the same mode stays asynchronous");
    }

    private RecordingRenderSectionManager prepareOccludedSections() {
        this.useAsyncSearches();
        var manager = this.renderer.getRenderSectionManager();
        manager.buildTestGeometry = true;
        manager.occludingSectionX = 1;
        for (int x = 0; x <= 2; x++) manager.onSectionAdded(x, 4, 0);
        this.renderer.setupTerrain(PLAYER_VIEWPORT, cameraState(64.0f), 1, false, true);
        assertEquals(3, manager.getVisibleChunkCount());
        return manager;
    }

    private void useAsyncSearches() {
        this.renderer.setWorld(null);
        this.renderer = new TestWorldRenderer() {
            @Override
            protected RecordingRenderSectionManager createRenderSectionManager(CommandList commandList) {
                return new RecordingRenderSectionManager(commandList) {
                    @Override
                    protected AsyncOcclusionMode getAsyncOcclusionMode() {
                        return AsyncOcclusionMode.EVERYTHING;
                    }
                };
            }
        };
        this.renderer.setWorld(this.world);
    }

    private static Viewport viewport() {
        return new Viewport((minX, minY, minZ, maxX, maxY, maxZ) -> true, new Vector3d(0.5, 70.0, 0.5));
    }

    private static SimpleWorldRenderer.CameraState cameraState(float fogDistance) {
        return new SimpleWorldRenderer.CameraState(0.5, 70.0, 0.5, 0.0f, 0.0f, fogDistance);
    }

    private static RenderPassConfiguration<Object> configuration() {
        TerrainRenderPass solid = TerrainRenderPass.builder()
                .name("solid")
                .pipelineState(TerrainRenderPass.PipelineState.DEFAULT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .vertexType(ChunkMeshFormats.COMPACT)
                .build();
        Material material = new Material(solid, AlphaCutoffParameter.ZERO, true);

        return new RenderPassConfiguration<>(Map.of(), Map.of(), material, material, material);
    }

    /**
     * Stands in for the game world: {@link SimpleWorldRenderer#setWorld} subscribes to the world's chunk tracker, and
     * nothing in these tests changes chunk load state.
     */
    private static final class TestWorld implements ChunkTrackerHolder {
        private final ChunkTracker tracker = new ChunkTracker();

        @Override
        public ChunkTracker sodium$getTracker() {
            return this.tracker;
        }
    }

    private static class TestWorldRenderer
            extends SimpleWorldRenderer<TestWorld, RecordingRenderSectionManager, Object, Object, Object> {
        private boolean deferUpdates;
        private boolean auxiliaryView;

        @Override
        protected boolean deferChunkUpdates() {
            return deferUpdates;
        }

        @Override
        protected boolean isAuxiliaryTerrainView() {
            return this.auxiliaryView;
        }

        @Override
        public int getEffectiveRenderDistance() {
            return RENDER_DISTANCE;
        }

        @Override
        protected RecordingRenderSectionManager createRenderSectionManager(CommandList commandList) {
            return new RecordingRenderSectionManager(commandList);
        }

        @Override
        protected ChunkRenderMatrices createChunkRenderMatrices() {
            return new ChunkRenderMatrices(new Matrix4f(), new Matrix4f());
        }

        @Override
        public int getMinimumBuildHeight() {
            return 0;
        }

        @Override
        public int getMaximumBuildHeight() {
            return 256;
        }

        @Override
        protected void renderBlockEntityList(List<Object> list, Object context) {
        }

        /**
         * The host marks the shadow pass for the duration of {@code setupShadowTerrain}; the manager reads that flag
         * in {@code isInShadowPass()}, which selects the shadow lists for this pass's scheduling.
         */
        @Override
        public void setupShadowTerrain(Viewport playerViewport, Viewport shadowViewport, CameraState cameraState,
                                       int frame, boolean spectator) {
            this.renderSectionManager.setShadowPass(true);

            try {
                super.setupShadowTerrain(playerViewport, shadowViewport, cameraState, frame, spectator);
            } finally {
                this.renderSectionManager.setShadowPass(false);
            }
        }
    }

    /**
     * Records the scheduling entry points of the passes so the upload order is observable, and builds every rebuild as
     * an empty section so an upload can be told apart from a dropped result without any geometry.
     */
    private static class RecordingRenderSectionManager extends RenderSectionManager {
        final List<String> events = new ArrayList<>();

        private boolean shadowPass;
        private boolean buildTestGeometry;
        private int occludingSectionX = Integer.MIN_VALUE;
        private boolean occlusionCulling;
        private @Nullable RuntimeException failureAfterTerrainSearch;

        RecordingRenderSectionManager(CommandList commandList) {
            super(CONFIGURATION, () -> new ChunkBuildContext(CONFIGURATION), NoopChunkRenderer::new,
                    RENDER_DISTANCE, commandList, 0, MAX_SECTION, -1, true);
        }

        void setShadowPass(boolean shadowPass) {
            this.shadowPass = shadowPass;
        }

        @Override
        public boolean isInShadowPass() {
            return this.shadowPass;
        }

        @Override
        public void updateChunks(boolean updateImmediately) {
            this.events.add("updateChunks");
            super.updateChunks(updateImmediately);
        }

        @Override
        public void uploadChunks() {
            this.events.add("upload");
            super.uploadChunks();
        }

        @Override
        public void updateForShadowPass(Viewport playerViewport, Viewport shadowViewport, int frame, boolean spectator) {
            this.events.add("updateForShadowPass");
            super.updateForShadowPass(playerViewport, shadowViewport, frame, spectator);
        }

        @Override
        public void update(Viewport positionedViewport, int frame, boolean spectator) {
            this.events.add("update");
            super.update(positionedViewport, frame, spectator);
            if (this.failureAfterTerrainSearch != null) throw this.failureAfterTerrainSearch;
        }

        RenderListManager terrainLists() {
            return this.renderListManager;
        }

        RenderListManager shadowLists() {
            return this.shadowRenderListManager;
        }

        @Override
        protected AsyncOcclusionMode getAsyncOcclusionMode() {
            return AsyncOcclusionMode.NONE;
        }

        @Override
        protected boolean useFogOcclusion() {
            return false;
        }

        @Override
        protected boolean useRasterOcclusionCulling() {
            return false;
        }

        @Override
        protected boolean shouldUseOcclusionCulling(Viewport viewport, boolean spectator) {
            return this.occlusionCulling;
        }

        @Override
        public FogService getFogService() {
            return FOG_SERVICE;
        }

        @Override
        protected boolean isSectionVisuallyEmpty(int x, int y, int z) {
            return false;
        }

        @Override
        protected @Nullable ChunkBuilderTask<ChunkBuildOutput> createRebuildTask(RenderSection render, int frame) {
            return new ChunkBuilderTask<>() {
                @Override
                public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken cancellationToken) {
                    BuiltRenderSectionData data = RenderSection.EMPTY_DATA;
                    if (buildTestGeometry) {
                        data = new BuiltRenderSectionData();
                        data.hasBlockGeometry = true;
                        data.visibilityData = render.getChunkX() == occludingSectionX
                                ? VisibilityEncoding.NULL : VisibilityEncoding.EVERYTHING;
                    }
                    return new ChunkBuildOutput(render, data, Reference2ReferenceMaps.emptyMap(), frame);
                }
            };
        }
    }

    /** A manager whose subclass hook reports that the shadow pass has nothing to search for. */
    private static final class GatedRenderSectionManager extends RecordingRenderSectionManager {
        private GatedRenderSectionManager(CommandList commandList) {
            super(commandList);
        }

        @Override
        protected boolean canSubmitShadowGraphSearch() {
            return false;
        }
    }

    private static final class NoopChunkRenderer implements ChunkRenderer {
        private final RenderPassConfiguration<?> configuration;

        private NoopChunkRenderer(RenderDevice device, RenderPassConfiguration<?> configuration) {
            this.configuration = configuration;
        }

        @Override
        public void render(ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                           TerrainRenderPass pass, CameraTransform occlusionCamera, CameraTransform camera) {
            throw new UnsupportedOperationException("These tests never draw terrain");
        }

        @Override
        public void delete(CommandList commandList) {
        }

        @Override
        public RenderPassConfiguration<?> getRenderPassConfiguration() {
            return this.configuration;
        }
    }

    private static final class TestFogService implements FogService {
        @Override
        public float getFogEnd() {
            return RENDER_DISTANCE;
        }

        @Override
        public float getFogStart() {
            return 0.0f;
        }

        @Override
        public float getFogDensity() {
            return 1.0f;
        }

        @Override
        public int getFogShapeIndex() {
            return FOG_SHAPE_SPHERICAL;
        }

        @Override
        public float getFogCutoff() {
            return RENDER_DISTANCE;
        }

        @Override
        public float[] getFogColor() {
            return new float[] {0.0f, 0.0f, 0.0f, 0.0f};
        }

        @Override
        public ChunkShaderComponent.Factory<?> getFogMode() {
            return null;
        }
    }
}
