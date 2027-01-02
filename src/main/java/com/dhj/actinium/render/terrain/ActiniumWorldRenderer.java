package com.dhj.actinium.render.terrain;

import com.dhj.actinium.api.render.terrain.TerrainProjection;
import com.dhj.actinium.world.WorldHeight;
import com.dhj.actinium.compat.ichunutil.PortalChunkRenderMatrices;
import com.dhj.actinium.render.ManagedCodeBoundary;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.dynamiclights.DynamicLights;
import com.dhj.actinium.render.entity.BoxVisibility;
import com.dhj.actinium.render.entity.EntityVisibility;
import com.dhj.actinium.render.terrain.fog.GLStateManagerFogService;
import com.dhj.actinium.render.translucency.TranslucencyLayers;
import com.dhj.actinium.render.translucency.TranslucentLayer;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.dhj.actinium.resourcepack.ctm.LinkedRandomColumns;
import com.dhj.actinium.resourcepack.ctm.TerrainPackRules;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.gtnewhorizons.angelica.rendering.tesr.AngelicaTesrMeshCache;
import com.gtnewhorizons.angelica.rendering.tesr.PendingTesrDraws;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBrackets;
import com.gtnewhorizons.angelica.rendering.tesr.TesrGlowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.TranslucentPeel;
import dhj.embeddedt.embeddium.api.debug.RenderDebugHooksHolder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.WorldRendererCompat;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.minecraft.client.Minecraft;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityMobSpawner;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraftforge.client.MinecraftForgeClient;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;
import net.coderbot.iris.pipeline.ShadowRenderer;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class ActiniumWorldRenderer extends SimpleWorldRenderer<WorldClient, VintageRenderSectionManager, BlockRenderLayer, TileEntity, ActiniumWorldRenderer.TileEntityRenderContext>
    implements WorldRendererCompat, BoxVisibility {
    private final TerrainViewChanges terrainViewChanges = new TerrainViewChanges();
    private boolean portalCamera;
    private ChunkRenderMatrices portalMatrices;
    private Viewport shadowPassPlayerViewport;
    private static int terrainReloadCount;
    private @Nullable TerrainReload.Binding terrainBinding;
    private WorldHeight height;
    private final BlockPos.MutableBlockPos heightProbe = new BlockPos.MutableBlockPos();
    private final SpawnerOcclusion spawnerOcclusion = new SpawnerOcclusion(pos ->
            this.world.isBlockLoaded(pos) && this.world.getBlockState(pos).isOpaqueCube());
    private final TileEntityDepthOrder tileEntityDepthOrder = new TileEntityDepthOrder();
    private final ObjectArrayList<TileEntity> sortedTileEntities = new ObjectArrayList<>();
    private final BlockEntityPassOrder blockEntityPassOrder = new BlockEntityPassOrder();
    private final EarlyBlockEntityRendering earlyBlockEntityRendering = new EarlyBlockEntityRendering();

    /** External meshes share the lifetime of the installed terrain renderer. */
    public static int getTerrainReloadCount() {
        return terrainReloadCount;
    }

    @Override
    protected void initRenderer(CommandList commandList) {
        if (this.terrainBinding != null && this.terrainBinding.suspended()) return;

        try {
            if (this.hasTerrainPipeline()) this.retireTerrain();
            super.initRenderer(commandList);
        } catch (RuntimeException | Error failure) {
            if (this.hasTerrainPipeline()) {
                try {
                    this.retireTerrain();
                } catch (RuntimeException | Error cleanup) {
                    if (failure != cleanup) failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
        if (this.renderSectionManager != null) terrainReloadCount++;
    }

    @Override
    protected void attachReadyChunks() {
        if (this.hasTerrainPipeline()) {
            if (this.terrainBinding == null) {
                this.terrainBinding = TerrainReload.INSTANCE.attach(this::suspendForResourceReload, this::resumeAfterResourceReload);
            }
            if (this.terrainBinding.suspended()) {
                // A reload listener created this camera before its models and atlas were ready.
                this.retireTerrain();
                return;
            }
        } else {
            this.detachTerrain();
        }
        super.attachReadyChunks();
    }

    @Override
    protected void unloadWorld() {
        this.detachTerrain();
        this.terrainViewChanges.reset();
        DynamicLights.unload(this.world);
        super.unloadWorld();
    }

    private void detachTerrain() {
        if (this.terrainBinding != null) {
            this.terrainBinding.close();
            this.terrainBinding = null;
        }
    }

    private void retireTerrain() {
        var manager = this.renderSectionManager;
        this.renderSectionManager = null;
        manager.destroy();
    }

    /** Joins all builders before any model or atlas data is replaced. */
    public boolean suspendForResourceReload() {
        if (this.renderSectionManager == null) {
            return false;
        }
        ManagedCodeBoundary.enter();
        try {
            if (this.terrainBinding != null) {
                this.retireTerrain();
            } else {
                this.renderSectionManager.destroy();
                this.renderSectionManager = null;
            }
            return true;
        } finally {
            ManagedCodeBoundary.exit();
        }
    }

    /** Restarts section builds using the models and sprites installed by the resource reload. */
    public void resumeAfterResourceReload() {
        ManagedCodeBoundary.enter();
        try {
            this.reload();
        } finally {
            ManagedCodeBoundary.exit();
        }
    }

    /**
     * @param shadowCollect when true, block entities are collected for the shadow pass instead of being drawn
     */
    public record TileEntityRenderContext(Map<Integer, DestroyBlockProgress> damagedBlocks, float partialTicks, boolean shadowCollect) {
        public TileEntityRenderContext(Map<Integer, DestroyBlockProgress> damagedBlocks, float partialTicks) {
            this(damagedBlocks, partialTicks, false);
        }
    }

    private final TileEntityRenderContext shadowCollectContext = new TileEntityRenderContext(Int2ObjectMaps.emptyMap(), 0.0f, true);

    /**
     * @return The ActiniumWorldRenderer based on the current dimension
     */
    public static ActiniumWorldRenderer instance() {
        return SimpleWorldRenderer.Provider.getWorldRenderer(Minecraft.getMinecraft().renderGlobal);
    }

    /**
     * @return The ActiniumWorldRenderer based on the current dimension, or null if none is attached
     */
    public static ActiniumWorldRenderer instanceNullable() {
        return SimpleWorldRenderer.Provider.getWorldRendererNullable(Minecraft.getMinecraft().renderGlobal);
    }

    @Override
    public int getMinimumBuildHeight() {
        return this.height.minY();
    }

    @Override
    public int getMaximumBuildHeight() {
        return this.height.maxY();
    }

    public void updateLinkedColumn(BlockPos pos, IBlockState previous, IBlockState replacement, boolean important) {
        var rules = TerrainPackRules.snapshot();
        if (rules == null || !rules.usesLinkedColumns() || previous.getBlock() == replacement.getBlock()) return;
        int top = LinkedRandomColumns.affectedTop(world, pos, previous.getBlock(), replacement.getBlock(), getMaximumBuildHeight() - 1);
        int firstSection = ((pos.getY() + 1) >> 4) + 1;
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        scheduleRebuildForChunks(x, firstSection, z, x, top >> 4, z, important);
    }

    @Override
    public int getEffectiveRenderDistance() {
        return Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
    }

    @Override
    protected int getShadowEffectiveRenderDistance() {
        return Math.max(1, this.getEffectiveRenderDistance());
    }

    @Override
    protected ChunkRenderMatrices createChunkRenderMatrices() {
        if (this.renderSectionManager != null && this.renderSectionManager.isInShadowPass()) {
            return new ChunkRenderMatrices(ShadowRenderer.PROJECTION, ShadowRenderer.MODELVIEW);
        }
        if (this.portalCamera) {
            return Objects.requireNonNull(this.portalMatrices, "Portal matrices must be captured before terrain rendering");
        }

        Viewport viewport = this.getLastViewport();
        boolean bypassFrustum = RenderWorldRecursionGuard.bypassesFrustumCulling() && viewport != null
                && viewport.bypassesTerrainFrustumCulling();
        return new ChunkRenderMatrices(RenderingState.INSTANCE.getProjectionMatrix(),
                Camera.INSTANCE.getModelViewMatrix(), bypassFrustum);
    }

    @Override
    protected VintageRenderSectionManager createRenderSectionManager(CommandList commandList) {
        this.height = WorldHeight.detect(this.world);
        return VintageRenderSectionManager.create(chooseVertexType(), this.world, this.getEffectiveRenderDistance(), commandList, this.height);
    }

    public void drawChunkLayer(BlockRenderLayer renderLayer, double x, double y, double z) {
        if (!this.portalCamera) {
            x = Camera.INSTANCE.getPos().x;
            y = Camera.INSTANCE.getPos().y;
            z = Camera.INSTANCE.getPos().z;
        }
        ChunkRenderMatrices matrices = createChunkRenderMatrices();
        this.prepareTerrainPasses(matrices, x, y, z);

        RenderDebugHooksHolder.check("actinium:draw-chunk-layer:" + renderLayer + ":before-super");
        boolean layered = renderLayer == BlockRenderLayer.TRANSLUCENT && TranslucencyLayers.INSTANCE.active()
            && this.renderSectionManager.getRenderPassConfiguration().vanillaRenderStages().get(renderLayer).stream()
                .anyMatch(this.renderSectionManager.getRenderLists()::hasPass);
        if (layered) {
            TranslucencyLayers.INSTANCE.begin(TranslucentLayer.TERRAIN);
        }
        try {
            super.drawChunkLayer(renderLayer, matrices, x, y, z);
        } finally {
            if (layered) {
                TranslucencyLayers.INSTANCE.end();
            }
        }
        RenderDebugHooksHolder.check("actinium:draw-chunk-layer:" + renderLayer + ":after-super");

        GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderDebugHooksHolder.check("actinium:draw-chunk-layer:" + renderLayer + ":after-reset-color");
    }

    public void drawChunkLayersDeduplicated(Collection<BlockRenderLayer> renderLayers, double x, double y, double z,
                                            Consumer<BlockRenderLayer> beforePass) {
        if (!this.portalCamera) {
            x = Camera.INSTANCE.getPos().x;
            y = Camera.INSTANCE.getPos().y;
            z = Camera.INSTANCE.getPos().z;
        }
        ChunkRenderMatrices matrices = createChunkRenderMatrices();
        this.prepareTerrainPasses(matrices, x, y, z);
        var entries = shadowPasses(renderLayers, this.getRenderPassConfiguration().vanillaRenderStages(),
                this.hasTerrainPipeline());
        if (entries.hasNext()) {
            CameraTransform occlusionCamera = this.getLastViewport().getTransform();
            CameraTransform realCamera = new CameraTransform(x, y, z);
            do {
                var entry = entries.next();
                TerrainRenderPass pass = entry.getKey();
                beforePass.accept(entry.getValue());
                this.renderSectionManager.renderLayer(matrices, pass, occlusionCamera, realCamera);
            } while (entries.hasNext());
        }

        GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    /** Shared stages use their first layer. Equal pipeline states can still own different terrain rows. */
    static Iterator<? extends Map.Entry<TerrainRenderPass, BlockRenderLayer>> shadowPasses(
            Collection<BlockRenderLayer> renderLayers, Map<?, Collection<TerrainRenderPass>> stages, boolean byIdentity) {
        if (byIdentity) {
            var passes = new Reference2ObjectLinkedOpenHashMap<TerrainRenderPass, BlockRenderLayer>();
            collectShadowPasses(renderLayers, stages, passes);
            return FastutilIterators.fastIterator(passes);
        }
        var passes = new Object2ObjectLinkedOpenHashMap<TerrainRenderPass, BlockRenderLayer>();
        collectShadowPasses(renderLayers, stages, passes);
        return FastutilIterators.fastIterator(passes);
    }

    private static void collectShadowPasses(Collection<BlockRenderLayer> renderLayers,
                                            Map<?, Collection<TerrainRenderPass>> stages,
                                            Map<TerrainRenderPass, BlockRenderLayer> passes) {
        for (BlockRenderLayer renderLayer : renderLayers) {
            Collection<TerrainRenderPass> layerPasses = stages.get(renderLayer);
            if (layerPasses != null) {
                for (TerrainRenderPass pass : layerPasses) {
                    passes.putIfAbsent(pass, renderLayer);
                }
            }
        }
    }

    /** Draws the pack overlay after weather and translucent layer composition, before final shader composition. */
    public static void drawPackOverlay(float partialTicks, Runnable setupFog) {
        var renderer = instanceNullable();
        if (renderer == null || renderer.renderSectionManager == null || renderer.currentViewport == null) return;
        if (renderer.renderSectionManager.isInShadowPass()) return;
        var material = renderer.renderSectionManager.getRenderPassConfiguration().namedMaterials().get(Pass.OVERLAY.key());
        if (material == null || !renderer.renderSectionManager.getRenderLists().hasPass(material.pass)) return;
        var client = Minecraft.getMinecraft();
        Entity view = client.getRenderViewEntity();
        if (view == null) return;
        double x = renderer.portalCamera ? view.lastTickPosX + (view.posX - view.lastTickPosX) * partialTicks : Camera.INSTANCE.getPos().x;
        double y = renderer.portalCamera ? view.lastTickPosY + (view.posY - view.lastTickPosY) * partialTicks : Camera.INSTANCE.getPos().y;
        double z = renderer.portalCamera ? view.lastTickPosZ + (view.posZ - view.lastTickPosZ) * partialTicks : Camera.INSTANCE.getPos().z;
        var pipeline = Iris.enabled ? Iris.getPipelineManager().getPipelineNullable() : null;
        var phase = pipeline == null ? null : pipeline.getPhase();
        int drawFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
        int readFramebuffer = GLSMFramebuffer.getReadFramebuffer();
        int program = GLSMPrograms.getActiveProgram();
        ManagedCodeBoundary.enter();
        GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_VIEWPORT_BIT | GL11.GL_POLYGON_BIT
                | GL11.GL_FOG_BIT | GL11.GL_LIGHTING_BIT);
        try {
            if (pipeline != null) pipeline.setPhase(WorldRenderingPhase.TERRAIN_TRANSLUCENT);
            setupFog.run();
            GLSMDepthStencilAlpha.enableDepthTest();
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            renderer.renderSectionManager.renderLayer(renderer.createChunkRenderMatrices(), material.pass,
                    renderer.currentViewport.getTransform(), new CameraTransform(x, y, z));
        } finally {
            try {
                if (pipeline != null) pipeline.setPhase(phase);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
                GLSMPrograms.glUseProgram(program);
                GLSMAttribStack.glPopAttrib();
            } finally {
                ManagedCodeBoundary.exit();
            }
        }
    }

    public void setCurrentViewport(Viewport viewport) {
        this.preserveDependentTerrainView(this.portalCamera);
        this.currentViewport = viewport;
    }

    @Override
    public Viewport getLastViewport() {
        return super.getLastViewport();
    }

    @Override
    public void markShadowGraphDirty() {
        getRenderSectionManager().markShadowGraphDirty();
    }

    @Override
    public void finishAllGraphUpdates() {
        getRenderSectionManager().finishAllGraphUpdates();
    }

    @Override
    public int getShadowSearchSubmissions() {
        return getRenderSectionManager().getShadowSearchSubmissions();
    }

    @Override
    public boolean isShadowSearchAsync() {
        return getRenderSectionManager().getAsyncOcclusionMode() != AsyncOcclusionMode.NONE;
    }

    /** iChun portals supply separate terrain matrices for recursive views. */
    public void setPortalCamera(boolean portalCamera) {
        this.preserveDependentTerrainView(portalCamera);
        this.portalCamera = portalCamera;
        this.portalMatrices = portalCamera ? PortalChunkRenderMatrices.capture() : null;
    }

    /** Portal views use their own matrices even when rendered outside a nested world pass. */
    public boolean isPortalCamera() {
        return this.portalCamera;
    }

    private boolean hasTerrainPipeline() {
        return this.renderSectionManager != null && this.renderSectionManager.terrainPipeline() != null;
    }

    private void preserveDependentTerrainView(boolean portalCamera) {
        if (this.hasTerrainPipeline()) {
            RenderWorldRecursionGuard.saveTerrainView(this, portalCamera);
        }
    }

    /** Captures the renderer state and the lists owned by its current section manager. */
    public @Nullable TerrainScope saveTerrainView() {
        VintageRenderSectionManager manager = this.renderSectionManager;
        if (manager == null || manager.terrainPipeline() == null) {
            return null;
        }

        WorldClient savedWorld = this.world;
        Viewport savedViewport = this.currentViewport;
        CameraState savedCameraState = this.lastCameraState;
        boolean savedPortalCamera = this.portalCamera;
        ChunkRenderMatrices savedPortalMatrices = this.portalMatrices;
        Viewport savedShadowPlayerViewport = this.shadowPassPlayerViewport;
        TerrainScope savedManagerView = manager.saveTerrainView();

        return () -> {
            if (this.world != savedWorld) {
                return;
            }
            this.currentViewport = savedViewport;
            this.lastCameraState = savedCameraState;
            this.portalCamera = savedPortalCamera;
            this.portalMatrices = savedPortalMatrices;
            this.shadowPassPlayerViewport = savedShadowPlayerViewport;
            if (this.renderSectionManager == manager) {
                savedManagerView.close();
            } else if (this.renderSectionManager != null) {
                this.renderSectionManager.markGraphDirty();
                this.renderSectionManager.markTerrainPreparationPending();
            }
        };
    }

    @Override
    public void setupTerrain(Viewport viewport, CameraState cameraState, int frame, boolean spectator, boolean updateChunksImmediately) {
        this.preserveDependentTerrainView(this.portalCamera);
        this.shadowPassPlayerViewport = null;
        if (!this.height.matches(this.world, this.heightProbe)) {
            this.reload();
            this.preserveDependentTerrainView(this.portalCamera);
        }
        boolean dependent = this.portalCamera || RenderWorldRecursionGuard.isNested()
                || this.hasTerrainPipeline() && RenderWorldRecursionGuard.isPortalSubview();
        if (!dependent) {
            Minecraft client = Minecraft.getMinecraft();
            if (this.terrainViewChanges.update(client.gameSettings.thirdPersonView,
                    RenderingState.INSTANCE.getProjectionMatrix().m11(), Camera.INSTANCE.getOffset())) {
                this.scheduleTerrainUpdate();
            }
            DynamicLights.update(this.world, client.player, viewport,
                    this.renderSectionManager::scheduleRenderOnlyRebuild);
        }
        TerrainProjection projection = dependent ? null : TerrainProjection.current();
        this.renderSectionManager.setTerrainProjection(projection);
        if (!this.portalCamera && RenderWorldRecursionGuard.bypassesFrustumCulling()) {
            viewport = viewport.withTerrainFrustumCullingDisabled();
        }
        Viewport previous = this.getLastViewport();
        if (projection != null && orthographicViewChanged(previous, viewport)) {
            this.renderSectionManager.markGraphDirty();
        }
        super.setupTerrain(viewport, cameraState, frame, spectator, updateChunksImmediately);

        this.renderSectionManager.markTerrainPreparationPending();
    }

    @Override
    protected void beginTerrainSetup(VintageRenderSectionManager manager, Viewport viewport, int frame, boolean shadow) {
        if (manager.terrainPipeline() == null) {
            return;
        }
        this.preserveDependentTerrainView(this.portalCamera);
        boolean portal = this.portalCamera || RenderWorldRecursionGuard.isPortalSubview();
        boolean nested = RenderWorldRecursionGuard.isNested();
        boolean primary = !shadow && !portal && RenderWorldRecursionGuard.isMainView() && this == instanceNullable();
        if (!shadow) {
            manager.setTerrainProjection(portal || nested ? null : TerrainProjection.current());
        }
        manager.beginTerrainView(viewport, frame, primary, shadow, portal);
    }

    @Override
    protected void finishTerrainSetup(VintageRenderSectionManager manager, boolean shadow, boolean completed) {
        if (manager != this.renderSectionManager || manager.terrainPipeline() == null) {
            return;
        }
        if (completed) {
            manager.endTerrainSetup(shadow);
        } else {
            manager.abortTerrainSetup(shadow);
        }
    }

    static boolean orthographicViewChanged(Viewport previous, Viewport current) {
        if (previous == null || current.getVpMatrix() == null
                || !current.getVpMatrix().equals(previous.getVpMatrix())) return true;
        CameraTransform before = previous.getTransform();
        CameraTransform after = current.getTransform();
        return before.x != after.x || before.y != after.y || before.z != after.z;
    }

    /**
     * Prepares the compute culling ranges of the frame's terrain passes on the first main terrain draw that needs
     * them. The section manager owns the culling backend and keeps the preparation pending across the shadow pass.
     */
    private void prepareTerrainPasses(ChunkRenderMatrices matrices, double x, double y, double z) {
        if (!this.renderSectionManager.needsTerrainPreparation()) {
            return;
        }
        this.renderSectionManager.prepareTerrainPasses(matrices, this.getLastViewport().getTransform(),
            new CameraTransform(x, y, z));
    }

    /**
     * Captured by the shadow-pass entry point before shadows are rendered: the shadow frustum's viewport cannot
     * stand in for the player camera's, which the terrain search the shadow pass runs is rooted at.
     */
    public void setShadowPassPlayerViewport(Viewport viewport) {
        this.preserveDependentTerrainView(this.portalCamera);
        this.shadowPassPlayerViewport = !this.portalCamera && RenderWorldRecursionGuard.bypassesFrustumCulling()
                ? viewport.withTerrainFrustumCullingDisabled() : viewport;
    }

    @Override
    public void setupShadowTerrain(Viewport shadowViewport, CameraState cameraState, int frame, boolean spectator) {
        this.preserveDependentTerrainView(this.portalCamera);
        Viewport playerViewport = this.shadowPassPlayerViewport;
        this.shadowPassPlayerViewport = null;

        if (playerViewport == null) {
            playerViewport = this.getLastViewport();
        }

        if (playerViewport == null) {
            throw new IllegalStateException("Player viewport must be captured before shadow terrain setup");
        }

        this.setupShadowTerrain(playerViewport, shadowViewport, cameraState, frame, spectator);
    }

    @Override
    public void setupShadowTerrain(Viewport playerViewport, Viewport shadowViewport, CameraState cameraState, int frame, boolean spectator) {
        this.preserveDependentTerrainView(this.portalCamera);
        super.setupShadowTerrain(playerViewport, shadowViewport, cameraState, frame, spectator);
        // Shadow collection needs the visible list without opening a TESR batch.
        super.renderBlockEntities(this.shadowCollectContext);
        RenderDebugHooksHolder.logShadowPassState(
            "collect-block-entities",
            true,
            true,
            true,
            true,
            true,
            this.renderSectionManager.getVisibleChunkCount(),
            -1,
            ShadowRenderer.visibleTileEntities.size() + ShadowRenderer.globalTileEntities.size()
        );
        RenderDebugHooksHolder.logShadowTerrainLayer(
            "culling",
            "fogOcclusion=false,occlusionCulling=false",
            this.renderSectionManager.getVisibleChunkCount()
        );
    }

    @Override
    protected @Nullable Predicate<RenderSection> globalBlockEntityFilter() {
        return this.hasTerrainPipeline() ? this.renderSectionManager::terrainVisible : null;
    }

    @Override
    protected int renderSectionBlockEntities(RenderSection section, List<TileEntity> blockEntities, boolean culled, TileEntityRenderContext renderContext) {
        if (renderContext.shadowCollect()) {
            (culled ? ShadowRenderer.visibleTileEntities : ShadowRenderer.globalTileEntities).addAll(blockEntities);
            return blockEntities.size();
        }

        return super.renderSectionBlockEntities(section, blockEntities, culled, renderContext);
    }

    public static CameraState captureCameraState(Entity viewEntity, double ticks) {
        Objects.requireNonNull(viewEntity, "viewEntity");
        double x = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * ticks;
        double y = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * ticks + (double) viewEntity.getEyeHeight();
        double z = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * ticks;

        float pitch = viewEntity.rotationPitch;
        float yaw = viewEntity.rotationYaw;
        float fogDistance = GLStateManagerFogService.INSTANCE.getFogCutoff();

        return new CameraState(x, y, z, pitch, yaw, fogDistance);
    }

    private boolean isSpawnerHidden(TileEntity spawner) {
        if (!ActiniumRuntime.options().performance.useEntityCulling || portalCamera
                || RenderWorldRecursionGuard.isNested() || ShaderProviderHolder.isShadowPass()
                || renderSectionManager.isInShadowPass() || DepthEcho.replaying()
                || Minecraft.getMinecraft().player.isSpectator()) {
            return false;
        }
        var camera = Camera.INSTANCE.getPos();
        if (spawner.getDistanceSq(camera.x, camera.y, camera.z) >= spawner.getMaxRenderDistanceSquared()) {
            return false;
        }
        return spawnerOcclusion.hidden(spawner.getPos(), camera.x, camera.y, camera.z);
    }

    @Override
    protected void renderBlockEntityList(List<TileEntity> list, TileEntityRenderContext tileEntityRenderContext) {
        int pass = MinecraftForgeClient.getRenderPass();
        float partialTicks = tileEntityRenderContext.partialTicks;

        final var size = list.size();
        final Object[] array = list instanceof ObjectArrayList<?> arrayList ? arrayList.elements() : null;
        for (int i = 0; i < size; i++) {
            TileEntity tileEntity = array == null ? list.get(i) : (TileEntity) array[i];
            if(!tileEntity.shouldRenderInPass(pass))
                continue;
            if (tileEntity.getClass() == TileEntityMobSpawner.class && isSpawnerHidden(tileEntity))
                continue;

            PendingTesrDraws.beforeTileEntity(tileEntity);
            TranslucentPeel.beforeBlockEntity();
            try {
                TileEntityRendererDispatcher.instance.render(tileEntity, partialTicks, -1);
            } catch(RuntimeException e) {
                if(tileEntity.isInvalid()) {
                    ActiniumRuntime.logger().error("Suppressing crash from invalid tile entity", e);
                } else {
                    throw e;
                }
            }
        }
    }

    private int renderSortedBlockEntities(TileEntityRenderContext context) {
        try {
            this.forEachVisibleBlockEntity(this.sortedTileEntities::add);
            this.tileEntityDepthOrder.sortBackToFront(this.sortedTileEntities,
                    TileEntityRendererDispatcher.staticPlayerX, TileEntityRendererDispatcher.staticPlayerY,
                    TileEntityRendererDispatcher.staticPlayerZ);
            this.renderBlockEntityList(this.sortedTileEntities, context);
            return this.sortedTileEntities.size();
        } finally {
            this.sortedTileEntities.clear();
        }
    }

    public void renderBlockEntitiesInWorldPass(TileEntityRenderContext context, boolean shadow) {
        int pass = MinecraftForgeClient.getRenderPass();
        long view = shadow ? 0 : RenderWorldRecursionGuard.outerPassId();
        if (pass == 1 && !this.blockEntityPassOrder.shouldDrawLate(view)) {
            return;
        }

        renderBlockEntitiesInPhase(pass, "block-entities-main", () -> this.renderBlockEntities(context));
        if (pass == 0 && view != 0) {
            this.blockEntityPassOrder.prepare(view);
        }
    }

    /** The caller runs after setTileEntities and MMCE and also covers vanilla TESR startup skips. */
    public void drawAfterEntities(Minecraft mc, float partialTicks) {
        long view = RenderWorldRecursionGuard.outerPassId();
        int pass = MinecraftForgeClient.getRenderPass();
        if (ShaderProviderHolder.isShadowPass() || !this.blockEntityPassOrder.claimWorldDraw(view, pass)) {
            return;
        }

        mc.entityRenderer.enableLightmap();
        try {
            inBlockEntityPhase(() -> WorldDrawStage.run(partialTicks));
        } finally {
            mc.entityRenderer.disableLightmap();
        }
    }

    public void renderBlockEntitiesBeforeTranslucent(Minecraft mc, TileEntityRenderContext context) {
        boolean layered = TranslucencyLayers.INSTANCE.active();
        long view = RenderWorldRecursionGuard.outerPassId();
        if (!this.blockEntityPassOrder.shouldDrawEarly(view, layered,
                ActiniumRuntime.options().performance.blockEntitiesBeforeTranslucentTerrain)) {
            return;
        }
        boolean blockEntities = this.blockEntityPassOrder.claimEarlyDraw(view)
                && (!layered || this.hasPassOneBlockEntities());
        boolean drawers = this.blockEntityPassOrder.claimWorldDraw(view, 1);
        if (!blockEntities && !drawers) {
            return;
        }

        this.earlyBlockEntityRendering.render(OpenGlHelper.lightmapTexUnit, () -> {
            RenderHelper.enableStandardItemLighting();
            mc.entityRenderer.enableLightmap();
        }, () -> {
            if (layered) {
                TranslucencyLayers.INSTANCE.begin(TranslucentLayer.BLOCK_ENTITIES);
            }
            try {
                Runnable draw = () -> {
                    if (blockEntities) this.renderBlockEntities(context);
                    if (drawers) WorldDrawStage.run(context.partialTicks());
                };
                if (layered) {
                    TesrGlowReplay.renderLayer(() -> renderBlockEntitiesInPhase(1, "block-entities-main-early", draw));
                } else {
                    renderBlockEntitiesInPhase(1, "block-entities-main-early", draw);
                }
            } finally {
                if (layered) {
                    TranslucencyLayers.INSTANCE.end();
                }
            }
        });
    }

    private boolean hasPassOneBlockEntities() {
        Iterator<TileEntity> blockEntities = this.blockEntityIterator();
        while (blockEntities.hasNext()) {
            if (blockEntities.next().shouldRenderInPass(1)) {
                return true;
            }
        }
        return false;
    }

    private static void renderBlockEntitiesInPhase(int pass, String timingStage, Runnable draw) {
        long startNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
        try {
            inBlockEntityPhase(draw);
        } finally {
            RenderDebugHooksHolder.recordRenderGlobalStageTiming(timingStage, pass, startNanos);
        }
    }

    private static void inBlockEntityPhase(Runnable draw) {
        boolean iris = Iris.enabled;
        if (iris) {
            GbufferPrograms.beginBlockEntities();
        }
        try {
            draw.run();
        } finally {
            if (iris) {
                GbufferPrograms.endBlockEntities();
            }
        }
    }

    @Override
    public int renderBlockEntities(TileEntityRenderContext tileEntityRenderContext) {
        int pass = MinecraftForgeClient.getRenderPass();
        return TesrBrackets.renderBlockEntities(pass, () -> {
            AngelicaTesrMeshCache.INSTANCE.tick();
            if (ActiniumRuntime.options().performance.translucencyMode.sorts()
                    && !RenderWorldRecursionGuard.isNested() && !ShaderProviderHolder.isShadowPass()) {
                return this.renderSortedBlockEntities(tileEntityRenderContext);
            }
            return super.renderBlockEntities(tileEntityRenderContext);
        });
    }

    private final BoxVisibility entityBoxVisibility = this::isBoxVisibleWithinVolume;

    /** Keeps annotated entities visible when their box misses the visible chunk graph. */
    public boolean isEntityVisible(Entity entity) {
        if (!ActiniumRuntime.options().performance.useEntityCulling || this.renderSectionManager.isInShadowPass()) {
            return true;
        }

        return EntityVisibility.isVisible(entity, entityBoxVisibility);
    }

    private ChunkVertexType chooseVertexType() {
        ShaderProvider provider = ShaderProviderHolder.getProvider();
        if (provider != null && provider.isShadersEnabled()) {
            ChunkVertexType shaderVertexType = provider.getVertexType(ChunkMeshFormats.VANILLA_LIKE);
            if (shaderVertexType != null && shaderVertexType != ChunkMeshFormats.VANILLA_LIKE) {
                return shaderVertexType;
            }
        }

        if (!ActiniumRuntime.options().performance.useCompactVertexFormat) {
            return ChunkMeshFormats.VANILLA_LIKE;
        }

        return VertexFetchMode.usePulling() ? ChunkMeshFormats.QUAD_RELATIVE : ChunkMeshFormats.COMPACT;
    }
}
