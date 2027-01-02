package com.dhj.actinium.render.terrain;

import com.dhj.actinium.api.render.terrain.TerrainProjection;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.api.render.terrain.TerrainRenderApi;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import dhj.embeddedt.embeddium.impl.render.chunk.*;
import lombok.Getter;
import net.coderbot.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionTicker;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.CachedBatch;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.render.culling.GpuTerrainCuller;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderTextureSlot;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.GenericSectionSpriteTicker;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import com.dhj.actinium.render.translucency.TranslucencyLayers;
import com.dhj.actinium.render.translucency.TranslucentLayer;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL32;
import dhj.embeddedt.embeddium.api.debug.RenderDebugHooksHolder;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import com.dhj.actinium.world.WorldHeight;
import com.dhj.actinium.compat.fluxloading.FluxLoadingCompat;
import com.dhj.actinium.world.WorldSlice;
import com.dhj.actinium.world.cloned.ChunkRenderContext;
import com.dhj.actinium.world.cloned.ClonedChunkSectionCache;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.render.terrain.compile.VintageChunkBuildContext;
import com.dhj.actinium.render.terrain.compile.task.ChunkBuilderMeshingTask;
import com.dhj.actinium.render.terrain.deferred.DeferredMeshScheduler;
import com.dhj.actinium.render.terrain.fog.GLStateManagerFogService;
import com.dhj.actinium.render.terrain.sprite.SpriteUtil;
import com.dhj.actinium.render.terrain.voxelization.ShadowVoxelizer;

import java.util.List;
import java.util.Objects;
import java.util.Set;

public class VintageRenderSectionManager extends RenderSectionManager {
    private final WorldClient world;
    @Getter
    private final ClonedChunkSectionCache sectionCache;
    private @Nullable TerrainScope terrainCameraRegistration;
    private int shadowSearchSubmissions;
    private final TerrainPassPreparation terrainPassPreparation = new TerrainPassPreparation();

    /**
     * Runs the render-thread capture of the deferred blocks and owns their pooled buffers and
     * snapshots. It outlives single builds: the pool is trimmed every frame and freed when the world
     * is left.
     */
    private final DeferredMeshScheduler deferredScheduler;

    /**
     * The context every deferred capture renders with. It is separate from the contexts of the build
     * threads so a capture cannot share render state with the build that handed a mesh over or with
     * the next build on that thread.
     */
    private final VintageChunkBuildContext captureContext;

    public VintageRenderSectionManager(RenderPassConfiguration<?> configuration, WorldClient world, int renderDistance,
                                       CommandList commandList, WorldHeight height) {
        super(configuration, () -> new VintageChunkBuildContext(world, configuration),
                ChunkRenderer::new,
                renderDistance, commandList, height.minSection(), height.maxSection(),
                ActiniumRuntime.options().performance.chunkBuilderThreads, true);
        this.world = world;
        this.sectionCache = new ClonedChunkSectionCache(world, height);
        this.captureContext = new VintageChunkBuildContext(world, configuration);
        this.deferredScheduler = new DeferredMeshScheduler(configuration, this.getBuilder(), () -> new WorldSlice(world),
                this::scheduleAsyncTask, this::cancelAsyncTask, this.getBuildResults());
        var factory = TerrainRenderApi.factory();
        if (factory != null) {
            try {
                this.openTerrainPipeline(access -> factory.open(world, access));
                if (this.terrainPipeline() != null) {
                    this.deferredScheduler.bindFrameCaptures(this.terrainPipeline());
                    this.terrainCameraRegistration = RenderWorldRecursionGuard.trackTerrainRenderer();
                }
            } catch (RuntimeException | Error failure) {
                try {
                    this.destroy();
                } catch (RuntimeException | Error cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }
    }

    public static VintageRenderSectionManager create(ChunkVertexType vertexType, WorldClient world, int renderDistance,
                                                      CommandList commandList, WorldHeight height) {
        return new VintageRenderSectionManager(VintageRenderPassConfigurationBuilder.build(vertexType),
                world, renderDistance, commandList, height);
    }

    @Override
    public FogService getFogService() {
        return GLStateManagerFogService.INSTANCE;
    }

    @Override
    protected Integer captureDimension() { return this.world.provider.getDimension(); }

    @Override
    protected AsyncOcclusionMode getAsyncOcclusionMode() {
        return ActiniumRuntime.options().performance.asyncOcclusionMode;
    }

    @Override
    protected boolean useRasterOcclusionCulling() {
        return ActiniumRuntime.options().performance.useRasterOcclusionCulling;
    }

    @Override
    protected boolean shouldRespectUpdateTaskQueueSizeLimit() {
        return true;
    }

    void setTerrainProjection(TerrainProjection projection) {
        ChunkRenderer renderer = (ChunkRenderer) this.chunkRenderer;
        if (renderer.projection != projection) {
            renderer.projection = projection;
            this.markGraphDirty();
        }
    }

    @Override
    public TerrainScope saveTerrainView() {
        var projection = ((ChunkRenderer) this.chunkRenderer).projection;
        var saved = super.saveTerrainView();
        return () -> {
            try {
                saved.close();
            } finally {
                this.setTerrainProjection(projection);
                this.markTerrainPreparationPending();
            }
        };
    }

    @Override
    protected boolean hasPerspectiveProjection() {
        return ((ChunkRenderer) this.chunkRenderer).projection == null;
    }

    @Override
    protected boolean useFogOcclusion() {
        if (!ActiniumRuntime.options().performance.useFogOcclusion) {
            return false;
        }

        if (ShaderProviderHolder.isShadowPass()) {
            // Iris/Sodium shadow rendering owns its caster distance through the shadow
            // frustum. The legacy fixed-function fog state belongs to the main view and
            // may truncate the shadow render list when it is reused here.
            return false;
        }

        if (!ShaderProviderHolder.isActive()) {
            return true;
        }

        return GLStateManagerFogService.INSTANCE.getFogMode() != ChunkFogMode.NONE;
    }

    @Override
    protected boolean shouldUseOcclusionCulling(Viewport positionedViewport, boolean spectator) {
        Minecraft client = Minecraft.getMinecraft();
        var pipeline = Iris.enabled ? Iris.getPipelineManager().getPipelineNullable() : null;
        if (!client.renderChunksMany || pipeline != null && pipeline.shouldDisableOcclusionCulling()) {
            return false;
        }

        var camera = client.getRenderViewEntity();
        if (spectator || (camera != null && camera.noClip)) {
            var pos = positionedViewport.getBlockCoord();
            return !this.world.getBlockState(new BlockPos(pos.x(), pos.y(), pos.z())).isOpaqueCube();
        }

        return true;
    }

    @Override
    protected boolean isSectionVisuallyEmpty(int x, int y, int z) {
        Chunk chunk = this.world.getChunk(x, z);
        if (chunk.isEmpty()) {
            return true;
        }
        return this.sectionCache.worldHeight().isSectionEmpty(chunk, y);
    }

    @Override
    protected @Nullable ChunkBuilderTask<ChunkBuildOutput> createRebuildTask(RenderSection render, int frame) {
        ChunkRenderContext context = WorldSlice.prepare(this.world, new SectionPos(render.getChunkX(), render.getChunkY(), render.getChunkZ()), this.sectionCache);

        if (context == null) {
            return null;
        }

        try {
            ChunkBuilderMeshingTask task = new ChunkBuilderMeshingTask(render, context, frame, this.cameraPosition,
                this.useRasterOcclusionCulling(), this.captureContext);
            task.bindScheduler(this.deferredScheduler,
                Objects.requireNonNull(render.getPendingUpdate(), "Pending update").isImportant(),
                () -> this.forceSectionRebuild(render.getChunkX(), render.getChunkY(), render.getChunkZ(), false));
            return task;
        } catch (RuntimeException | Error failure) {
            context.release();
            throw failure;
        }
    }

    @Override
    protected boolean allowImportantRebuilds() {
        return !ActiniumRuntime.options().performance.alwaysDeferChunkUpdates;
    }

    @Override
    protected void invalidateCachedSectionData(int x, int y, int z) {
        this.sectionCache.invalidate(x, y, z);
    }

    @Override
    public void updateChunks(boolean updateImmediately) {
        boolean batch = this.deferredScheduler.beginFrameCapture(RenderFrames.current());
        try {
            this.sectionCache.cleanup();
            super.updateChunks(updateImmediately);
            this.deferredScheduler.update(batch);
            FluxLoadingCompat.onRenderSectionManagerUpdateChunks();
        } finally {
            this.deferredScheduler.endFrameCapture(batch);
        }
    }

    @Override
    protected void finishBlockingTerrain() {
        this.deferredScheduler.runImportant();
    }

    @Override
    protected boolean canFinishVisibleTerrain() {
        return this.deferredScheduler.canRunVisible();
    }

    @Override
    protected void finishVisibleTerrain(Set<TerrainTask> selected) {
        this.deferredScheduler.runVisible(selected);
    }

    @Override
    protected int normalRebuildBudget() {
        return this.deferredScheduler.normalRebuildBudget(super.normalRebuildBudget());
    }

    @Override
    public void destroy() {
        this.deferredScheduler.markDestroyed();
        try {
            super.destroy();
            if (this.terrainPipeline() == null) this.releaseDeferredResources();
        } finally {
            if (this.terrainCameraRegistration != null) {
                this.terrainCameraRegistration.close();
                this.terrainCameraRegistration = null;
            }
        }
    }

    @Override
    protected void releaseDeferredResources() {
        if (this.terrainPipeline() != null) {
            try (var cleanup = new TerrainCleanup()) {
                cleanup.run(this.deferredScheduler::runImportant);
                cleanup.run(this.deferredScheduler::releaseOrphans);
                cleanup.run(this.captureContext::destroy);
            }
            return;
        }
        try {
            this.deferredScheduler.runImportant();
        } finally {
            try {
                this.deferredScheduler.releaseOrphans();
            } finally {
                this.captureContext.destroy();
            }
        }
    }

    /** Some tile entities initialize their rendering state when their bounds are first queried. */
    @SuppressWarnings("unchecked")
    private static void retrieveBBForList(List<?> blockEntities) {
        if (!blockEntities.isEmpty()) {
            for (var be : (List<TileEntity>)blockEntities) {
                be.getRenderBoundingBox();
            }
        }
    }

    @Override
    protected boolean updateSectionInfo(RenderSection render, @Nullable BuiltRenderSectionData info) {
        this.prepareSectionInfo(info);
        return super.updateSectionInfo(render, info);
    }

    @Override
    protected void prepareSectionInfo(@Nullable BuiltRenderSectionData info) {
        if (info instanceof MinecraftBuiltRenderSectionData<?,?> mcData) {
            retrieveBBForList(mcData.culledBlockEntities);
            retrieveBBForList(mcData.globalBlockEntities);
        }
    }

    @Override
    protected @Nullable SectionTicker createSectionTicker() {
        return new GenericSectionSpriteTicker<>(SpriteUtil::markSpriteActive);
    }

    @Override
    public boolean isInShadowPass() {
        return ShaderProviderHolder.isShadowPass();
    }

    /** Marks only the shadow lists dirty: the shadow pass searches again, the terrain lists keep their own state. */
    public void markShadowGraphDirty() {
        if (this.shadowRenderListManager != null) {
            this.shadowRenderListManager.setNeedsUpdate(true);
        }
    }

    @Override
    protected boolean canSubmitShadowGraphSearch() {
        return super.canSubmitShadowGraphSearch() && this.shadowRenderListManager.isNeedsUpdate();
    }

    @Override
    protected void submitShadowGraphSearch(Viewport playerViewport, Viewport shadowViewport, int frame) {
        super.submitShadowGraphSearch(playerViewport, shadowViewport, frame);
        this.shadowSearchSubmissions++;
    }

    @Override
    protected Viewport captureShadowReceiverViewport(Viewport playerViewport) {
        if (playerViewport.getVpMatrix() != null) {
            return playerViewport;
        }

        // A transformed portal camera can provide a box test without a viewport matrix.
        // Its receiver search uses the captured camera matrices and retains the no-raster path.
        Matrix4f viewProjection = new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferProjection())
                .mul(Camera.INSTANCE.getModelViewMatrix());
        FrustumIntersection frustum = new FrustumIntersection(viewProjection);
        CameraTransform origin = playerViewport.getTransform();
        return new Viewport(frustum::testAab, new Vector3d(origin.x, origin.y, origin.z));
    }

    /** @return how many shadow searches this manager has submitted; a change across a shadow pass means new lists. */
    public int getShadowSearchSubmissions() {
        return this.shadowSearchSubmissions;
    }

    @Override
    public void renderLayer(ChunkRenderMatrices matrices, TerrainRenderPass pass, CameraTransform occlusionCamera, CameraTransform camera) {
        if (ShaderProviderHolder.isShadowPass()) {
            RenderDebugHooksHolder.logShadowTerrainLayer("before-render-layer", pass.name(), getVisibleChunkCount());
        }
        super.renderLayer(matrices, pass, occlusionCamera, camera);
    }

    /**
     * Marks the render lists of the terrain setup that just ran as needing their compute culling preparation.
     *
     * <p>The preparation waits for the first main terrain draw of the frame instead of running during the setup: the
     * shadow pass draws after the setup, and its walk over the shadow render lists discards prepared command ranges.
     */
    public void markTerrainPreparationPending() {
        this.terrainPassPreparation.markPending();
    }

    /** Returns whether the current main terrain draw still needs compute preparation inputs. */
    public boolean needsTerrainPreparation() {
        return this.terrainPassPreparation.needsPreparation(this.isInShadowPass());
    }

    /**
     * Prepares the compute culling ranges of every pass of the current render lists, once per terrain setup.
     *
     * <p>Shadow draws leave the preparation pending, because they draw the shadow render lists and the next main draw
     * searches its own. A preparation that throws leaves it pending as well, so the next draw prepares again instead
     * of drawing ranges that were never culled.
     */
    public void prepareTerrainPasses(ChunkRenderMatrices matrices, CameraTransform occlusionCamera, CameraTransform camera) {
        this.terrainPassPreparation.prepareIfPending(this.isInShadowPass(),
            () -> this.dispatchTerrainPasses(matrices, occlusionCamera, camera));
    }

    /**
     * Runs the culling preparation of every pass of the current render lists through the chunk renderer of this
     * manager, which owns the culling backend.
     */
    private void dispatchTerrainPasses(ChunkRenderMatrices matrices, CameraTransform occlusionCamera, CameraTransform camera) {
        var renderer = (ChunkRenderer) this.chunkRenderer;
        if (renderer.culler == null) return;
        var lists = this.getRenderLists();
        var pipeline = this.terrainPipeline();
        if (pipeline == null) {
            renderer.prepareTerrainPasses(lists, matrices, occlusionCamera, camera);
        } else if (lists.terrainView() != null) {
            try (TerrainScope ignored = pipeline.enterView(lists.terrainView(), null, camera);
                 TerrainScope indices = this.prepareTerrainIndices(lists, camera)) {
                if (lists.terrainCurrent()) {
                    renderer.prepareTerrainPasses(lists, matrices, occlusionCamera, camera);
                }
            }
        }
    }

    static class ChunkRenderer extends DefaultChunkRenderer {
        private static final Logger LOGGER = LogManager.getLogger("ActiniumChunkRenderer");

        private GlProgram<? extends ChunkShaderInterface> actiniumProgram;
        private TerrainProjection projection;
        private boolean usingActiniumProgram;
        private boolean layeredTerrainPass;
        private final GpuTerrainCuller culler = createCuller();
        private final ReusableCachedBatch gpuBatch = new ReusableCachedBatch();
        private final ShadowVoxelizer shadowVoxelizer = ShadowVoxelizer.create();

        public ChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration) {
            super(device, renderPassConfiguration, GLStateManagerFogService.INSTANCE);

            ShaderProvider provider = ShaderProviderHolder.getProvider();
            if (provider != null) {
                provider.setRenderPassConfiguration(renderPassConfiguration);
            }
        }

        private static @Nullable GpuTerrainCuller createCuller() {
            GpuCulling.Availability availability = GpuCulling.availability();
            if (availability != GpuCulling.Availability.AVAILABLE) {
                LOGGER.info("GPU chunk culling unavailable ({}), terrain stays on CPU culling", availability);
                // The renderer this call belongs to never reaches the compute path, so nothing may keep the mirror and
                // the compute program of an earlier renderer alive. The selected mode stays as configured.
                GpuCulling.shutdown();
                return null;
            }

            LOGGER.info("GPU chunk culling available, mode={}", GpuCulling.mode());
            return new GpuTerrainCuller(GpuCulling.culler(), GpuCulling.sectionMeta());
        }

        /**
         * Prepares the command ranges of every pass of {@code renderLists} for the draw that is about to start.
         */
        void prepareTerrainPasses(ChunkRenderListIterable renderLists, ChunkRenderMatrices matrices,
                                  CameraTransform occlusionCamera, CameraTransform camera) {
            if (this.culler == null) {
                return;
            }

            this.culler.prepareAllPasses(matrices, renderLists, occlusionCamera, camera, this.useBlockFaceCulling());
        }

        @Override
        public void render(ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                           TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
            if (this.culler != null) {
                this.culler.beginRenderPass(matrices, renderLists, renderPass, occlusionCamera, camera, this.useBlockFaceCulling());
            }

            try {
                final boolean firstVertex = renderPass.primitiveType() == QuadPrimitiveType.TRIANGULATED_FIRST_VERTEX;
                final int previous = firstVertex ? GLSMQueries.glGetInteger(GL32.GL_PROVOKING_VERTEX) : 0;
                if (firstVertex) GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION);
                try {
                    super.render(matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
                } finally {
                    if (firstVertex) GLSMDraws.glProvokingVertex(previous);
                }
            } finally {
                if (this.culler != null) {
                    this.culler.endPass();
                }
            }
        }

        @Override
        protected @Nullable ChunkAnimationProvider prepareTerrainPass(ChunkRenderMatrices matrices, ChunkRenderListIterable lists,
                                                                     TerrainRenderPass pass, CameraTransform occlusionCamera,
                                                                     CameraTransform camera, long timestamp) {
            var animations = super.prepareTerrainPass(matrices, lists, pass, occlusionCamera, camera, timestamp);
            return shadowVoxelizer.voxelize(matrices, lists, pass, pass.vertexType().getVertexFormat(),
                occlusionCamera, camera, useBlockFaceCulling(), timestamp, animations);
        }

        @Override
        protected SectionRenderDataStorage.BatchCacheParams batchCacheParams(boolean useBlockFaceCulling) {
            return SectionRenderDataStorage.BatchCacheParams.of(useBlockFaceCulling,
                ShaderProviderHolder.isShadowPass() ? 1 : 0);
        }

        @Override
        protected @Nullable CachedBatch getRegionBatch(CommandList commandList,
                                                       RenderRegion region,
                                                       SectionRenderDataStorage storage,
                                                       ChunkRenderList renderList,
                                                       CameraTransform occlusionCamera,
                                                       TerrainRenderPass renderPass,
                                                       SectionRenderDataStorage.BatchCacheParams cacheParams) {
            if (this.culler != null && this.culler.isComputeActiveThisPass() && !region.hasMultipleGeometryPages()) {
                return this.gpuBatch.wrap(this.culler.batchForRegion(region));
            }

            return super.getRegionBatch(commandList, region, storage, renderList, occlusionCamera, renderPass, cacheParams);
        }

        @Override
        public void delete(CommandList commandList) {
            super.delete(commandList);
            this.shadowVoxelizer.delete();

            if (this.culler != null) {
                this.culler.delete();
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        protected void begin(TerrainRenderPass pass) {
            ShaderProvider provider = ShaderProviderHolder.getProvider();
            if (provider != null && provider.isShadersEnabled()) {
                GlProgram<? extends ChunkShaderInterface> override = provider.getShaderOverride(pass);
                if (override != null) {
                    pass.startDrawing();
                    this.activeProgram = (GlProgram<ChunkShaderInterface>) override;
                    this.actiniumProgram = override;
                    this.usingActiniumProgram = true;
                    try {
                        override.bind();
                        override.getInterface().setupState(pass);
                        pass.setupDrawingState();
                    } catch (RuntimeException | Error failure) {
                        endFailedPass(pass, failure);
                        throw failure;
                    }
                    return;
                }
            }

            this.usingActiniumProgram = false;
            this.actiniumProgram = null;
            super.begin(pass);
            this.layeredTerrainPass = this.activeProgram != null
                && pass.extraDefines().containsKey("TRANSLUCENCY_SPLIT")
                && TranslucencyLayers.INSTANCE.isOpenLayer(TranslucentLayer.TERRAIN);
            if (this.layeredTerrainPass) {
                try {
                    GLSMDepthStencilAlpha.glDepthMask(true);
                    TranslucencyLayers.INSTANCE.beginTerrainSplit(this.activeProgram.handle());
                } catch (RuntimeException | Error failure) {
                    this.layeredTerrainPass = false;
                    try {
                        super.end(pass);
                    } catch (RuntimeException | Error cleanupFailure) {
                        failure.addSuppressed(cleanupFailure);
                    }
                    throw failure;
                }
            }
        }

        @Override
        protected void end(TerrainRenderPass pass) {
            if (this.usingActiniumProgram && this.actiniumProgram != null) {
                try {
                    RenderDebugHooksHolder.logCurrentFramebufferSamples("terrain:" + pass.name(), 1);
                } finally {
                    this.actiniumProgram = null;
                    this.usingActiniumProgram = false;
                    super.end(pass);
                }
                return;
            }

            try {
                if (this.layeredTerrainPass) {
                    TranslucencyLayers.INSTANCE.endTerrainSplit();
                }
            } finally {
                this.layeredTerrainPass = false;
                super.end(pass);
            }
        }

        @Override
        public boolean useBlockFaceCulling(){
            return (this.projection == null || ShaderProviderHolder.isShadowPass())
                    && ActiniumRuntime.options().performance.useBlockFaceCulling && ShaderProviderHolder.shouldUseFaceCulling();
        }

        @Override
        protected void configureShaderInterface(ChunkShaderInterface shader) {
            shader.setTextureSlot(ChunkShaderTextureSlot.BLOCK, 0);
            shader.setTextureSlot(ChunkShaderTextureSlot.LIGHT, 1);
            shader.setTextureSlot(ChunkShaderTextureSlot.ATLAS_EDGE_MASK,
                    VintageRenderPassConfigurationBuilder.ATLAS_EDGE_MASK_TEXTURE_UNIT);
        }

        /**
         * Carries the compute culler's per-region indirect draw range into the CPU renderer's batch loop. The batch
         * object is reused for every region, since the culler owns the ranges and this wrapper only hands them over.
         */
        private static final class ReusableCachedBatch extends CachedBatch {
            private static final byte[] NO_SECTIONS = new byte[0];

            private MultiDrawBatch batch;

            ReusableCachedBatch() {
                // The culler owns the draw ranges and this wrapper carries none of the CPU-side buffers, so the batch
                // has no tessellation of its own. The render loop prepares the pass's tessellation when it is null.
                super(null, null, NO_SECTIONS, 0, 0, 0, 0, 0, 0, 0);
            }

            CachedBatch wrap(@Nullable MultiDrawBatch batch) {
                this.batch = batch;
                return this;
            }

            @Override
            public @Nullable MultiDrawBatch getBatch() {
                return this.batch;
            }
        }
    }
}
