package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.compat.ichunutil.PortalViewportProvider;
import com.dhj.actinium.compat.mmce.MmceControllerRenderCompat;
import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.debug.TerrainPassCapture;
import com.dhj.actinium.mixinterface.features.iris.RenderManagerRendererAccess;
import com.dhj.actinium.render.BoundingBoxOutline;
import com.dhj.actinium.render.ManagedCodeBoundary;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.WeatherRenderer;
import com.dhj.actinium.render.entity.DroppedItemLimiter;
import com.dhj.actinium.render.entity.EntityGatherer;
import com.dhj.actinium.render.entity.EntityPassOrder;
import com.dhj.actinium.render.entity.EntityRendererList;
import com.dhj.actinium.render.entity.EntityRendererSelection;
import com.dhj.actinium.render.entity.EntityVisibility;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.terrain.LeafRenderQuality;
import com.dhj.actinium.render.terrain.TileEntityGlStateGuard;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.shadows.ShadowRenderingState;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.rendering.DeferredEntityOverlay;
import com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import dhj.embeddedt.embeddium.api.debug.RenderDebugHooksHolder;
import dhj.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer;
import dhj.embeddedt.embeddium.impl.render.viewport.ViewportProvider;
import net.coderbot.iris.Iris;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.World;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Mixin(RenderGlobal.class)
public abstract class MixinRenderGlobal implements SimpleWorldRenderer.Provider<ActiniumWorldRenderer> {

    /** Removes the strip connectors that become visible under smooth shader interpolation. */
    @Inject(method = "drawBoundingBox(DDDDDDFFFF)V", at = @At("HEAD"), cancellable = true)
    private static void actinium$drawIndependentBoundingBoxEdges(
        double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
        float red, float green, float blue, float alpha, CallbackInfo ci
    ) {
        Tessellator tessellator = Tessellator.getInstance();
        BoundingBoxOutline.build(tessellator.getBuffer(), minX, minY, minZ, maxX, maxY, maxZ,
            red, green, blue, alpha);
        tessellator.draw();
        ci.cancel();
    }

    @Shadow
    @Final
    private Map<Integer, DestroyBlockProgress> damagedBlocks;

    @Shadow @Final private Minecraft mc;
    @Shadow
    @Final
    private RenderManager renderManager;
    @Shadow
    private int countEntitiesRendered;

    @Shadow
    protected abstract boolean isOutlineActive(Entity entityIn, Entity viewer, ICamera camera);

    /**
     * Vanilla's single-argument overload. It is deliberately left unmodified and invoked from the
     * overwritten entry point below, so injections anchored inside it stay reachable.
     */
    @Shadow
    private void renderBlockLayer(BlockRenderLayer blockLayerIn) {
        throw new AssertionError();
    }

    @Shadow
    private WorldClient world;
    @Shadow
    @Final
    private Set<TileEntity> setTileEntities;
    private ActiniumWorldRenderer renderer;

    @Redirect(method = "loadRenderers", at = @At(value = "FIELD", target = "Lnet/minecraft/client/settings/GameSettings;renderDistanceChunks:I", ordinal = 1))
    private int nullifyBuiltChunkStorage(GameSettings settings) {
        // Do not allow any resources to be allocated
        return 0;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void init(Minecraft minecraft, CallbackInfo ci) {
        this.renderer = new ActiniumWorldRenderer();
    }

    @Override
    public ActiniumWorldRenderer celeritas$getWorldRenderer() {
        return this.renderer;
    }

    @Inject(method = "setWorldAndLoadRenderers", at = @At("RETURN"))
    private void onWorldChanged(WorldClient world, CallbackInfo ci) {
        ManagedCodeBoundary.enter();

        try {
            WeatherRenderer.clear();
            this.actinium$droppedItems.reset();
            this.renderer.setWorld(world);
        } finally {
            ManagedCodeBoundary.exit();
        }
    }

    /**
     * @reason Redirect to our renderer
     * @author JellySquid
     */
    @Overwrite
    public int getRenderedChunks() {
        return this.renderer.getVisibleChunkCount();
    }

    /**
     * @reason Redirect the check to our renderer
     * @author JellySquid
     */
    @Overwrite
    public boolean hasNoChunkUpdates() {
        return this.renderer.isTerrainRenderComplete();
    }

    @Inject(method = "setDisplayListEntitiesDirty", at = @At("RETURN"))
    private void onTerrainUpdateScheduled(CallbackInfo ci) {
        this.renderer.scheduleTerrainUpdate();
    }

    /**
     * @reason Redirect the chunk layer render passes to our renderer. The four-argument entry point is
     * overwritten, while the single-argument overload it normally calls is left vanilla and invoked
     * below, so injections anchored inside that overload keep firing. Overwriting the overload itself
     * would break them: Mixin refuses instruction-level injection points in a method that a
     * higher-priority mixin has already merged.
     * @author JellySquid
     */
    @Overwrite
    public int renderBlockLayer(BlockRenderLayer blockLayerIn, double partialTicks, int pass, Entity entityIn) {
        WorldRenderingPipeline pipeline = Iris.enabled ? Iris.getPipelineManager().getPipelineNullable() : null;
        if (blockLayerIn == BlockRenderLayer.TRANSLUCENT && !ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
            if (pipeline != null && IrisApiV0Impl.INSTANCE.isShaderPackInUse()) {
                this.actinium$beginIrisTranslucents(pipeline, (float) partialTicks);
            }
            this.renderer.renderBlockEntitiesBeforeTranslucent(this.mc,
                    new ActiniumWorldRenderer.TileEntityRenderContext(damagedBlocks, (float) partialTicks));
        }
        if (pipeline != null) {
            switch (blockLayerIn) {
                case SOLID -> pipeline.setPhase(WorldRenderingPhase.TERRAIN_SOLID);
                case CUTOUT_MIPPED -> pipeline.setPhase(WorldRenderingPhase.TERRAIN_CUTOUT_MIPPED);
                case CUTOUT -> pipeline.setPhase(WorldRenderingPhase.TERRAIN_CUTOUT);
                case TRANSLUCENT -> pipeline.setPhase(WorldRenderingPhase.TERRAIN_TRANSLUCENT);
            }
        }
        ManagedCodeBoundary.enter();

        RenderHelper.disableStandardItemLighting();

        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.bindTexture(this.mc.getTextureMapBlocks().getGlTextureId());
        GlStateManager.enableTexture2D();

        if (blockLayerIn == BlockRenderLayer.TRANSLUCENT) {
            // Run vanilla's overload so third-party injections anchored inside it stay reachable (its
            // enableLightmap call is one such anchor). Its renderContainer pass draws nothing, since
            // Celeritas owns chunk rendering and never populates that container.
            try (CaptureScope ignored = TerrainPassCapture.open("vanilla_translucent", pass)) {
                this.renderBlockLayer(blockLayerIn);
            }
        }

        this.mc.entityRenderer.enableLightmap();

        double d3 = entityIn.lastTickPosX + (entityIn.posX - entityIn.lastTickPosX) * partialTicks;
        double d4 = entityIn.lastTickPosY + (entityIn.posY - entityIn.lastTickPosY) * partialTicks + entityIn.getEyeHeight();
        double d5 = entityIn.lastTickPosZ + (entityIn.posZ - entityIn.lastTickPosZ) * partialTicks;

        long drawStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
        try (CaptureScope ignored = TerrainPassCapture.open(blockLayerIn, pass)) {
            this.renderer.drawChunkLayer(blockLayerIn, d3, d4, d5);
        } finally {
            String layerName = blockLayerIn.name().toLowerCase(Locale.ROOT);
            RenderDebugHooksHolder.recordRenderGlobalStageTiming("terrain-" + layerName, pass, drawStartNanos);
            ManagedCodeBoundary.exit();
        }

        this.mc.entityRenderer.disableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);

        if (pipeline != null) {
            pipeline.setPhase(WorldRenderingPhase.NONE);
        }

        return 1;
    }

    /**
     * @reason Redirect the terrain setup phase to our renderer
     * @author JellySquid
     */
    @WrapMethod(method = "setupTerrain")
    private void actinium$setupTerrain(
        Entity entity,
        double tick,
        ICamera camera,
        int frame,
        boolean spectator,
        Operation<Void> original
    ) {
        boolean portalCamera = camera instanceof PortalViewportProvider;
        if (portalCamera) {
            original.call(entity, tick, camera, frame, spectator);
        }

        ManagedCodeBoundary.enter();

        try {
            this.renderer.setPortalCamera(portalCamera);
            this.renderer.setupTerrain(((ViewportProvider)camera).sodium$createViewport(), ActiniumWorldRenderer.captureCameraState(entity, tick),
                    frame, spectator, !portalCamera && ReplayCapture.needsImmediateTerrain());
        } finally {
            ManagedCodeBoundary.exit();
        }
    }

    /**
     * @reason Redirect chunk updates to our renderer
     * @author JellySquid
     */
    @Overwrite
    public void markBlocksForUpdate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean important) {
        this.renderer.scheduleRebuildForBlockArea(minX, minY, minZ, maxX, maxY, maxZ, important);
    }

    @Inject(method = "notifyBlockUpdate", at = @At("RETURN"))
    private void actinium$updateLinkedColumn(World world, BlockPos pos, IBlockState previous, IBlockState replacement,
                                            int flags, CallbackInfo ci) {
        this.renderer.updateLinkedColumn(pos, previous, replacement, (flags & 8) != 0);
    }

    // The following two redirects force light updates to trigger chunk updates and not check vanilla's chunk renderer
    // flags
    @Redirect(method = "updateClouds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher;hasNoFreeRenderBuilders()Z"))
    private boolean alwaysHaveBuilders(ChunkRenderDispatcher instance) {
        return false;
    }

    @Redirect(method = "updateClouds", at = @At(value = "INVOKE", target = "Ljava/util/Set;isEmpty()Z", ordinal = 1))
    private boolean alwaysHaveNoTasks(Set instance) {
        return true;
    }

    @Inject(method = "loadRenderers", at = @At("HEAD"))
    private void actinium$takeOverGraphicsQuality(CallbackInfo ci) {
        LeafRenderQuality.pinFancyGraphics(this.mc.gameSettings);
    }

    @Inject(method = "loadRenderers", at = @At("RETURN"))
    private void onReload(CallbackInfo ci) {
        ManagedCodeBoundary.enter();

        try {
            LeafRenderQuality.apply(ActiniumRuntime.options().quality.leavesQuality, this.mc.gameSettings.fancyGraphics);
            this.renderer.reload();
        } finally {
            ManagedCodeBoundary.exit();
        }
    }

    @Inject(method = "renderEntities", at = @At("HEAD"))
    private void actinium$clearDeferredOverlays(Entity entityIn, ICamera camera, float partialTicks, CallbackInfo ci) {
        actinium$outlineRenderers.clear();
        actinium$multipassRenderers.clear();
        if (MinecraftForgeClient.getRenderPass() == 0) {
            DeferredEntityOverlay.clear();
        }
    }

    @Redirect(method = "renderEntities", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/RenderManager;renderEntityStatic(Lnet/minecraft/entity/Entity;FZ)V"))
    private void actinium$sampleRemainingEntityLight(RenderManager manager, Entity entity,
                                                     float partialTicks, boolean fancy) {
        if (((RenderManagerRendererAccess) manager).actinium$isRenderingOutlines()) {
            final Render<Entity> selected = actinium$outlineRenderers.next(entity);
            if (selected != null) {
                EntityRenderCalls.renderStatic(manager, selected, entity, partialTicks, fancy);
                return;
            }
        }
        EntityRenderCalls.renderStatic(manager, entity, partialTicks, fancy);
    }

    @Redirect(method = "renderEntities", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/RenderManager;renderMultipass(Lnet/minecraft/entity/Entity;F)V"))
    private void actinium$sampleMultipassEntityLight(RenderManager manager, Entity entity, float partialTicks) {
        final Render<Entity> selected = actinium$multipassRenderers.next(entity);
        if (selected != null) {
            EntityRenderCalls.renderManagerMultipass(manager, selected, entity, partialTicks);
        } else {
            EntityRenderCalls.renderManagerMultipass(manager, entity, partialTicks);
        }
    }

    @Inject(method = "renderEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderHelper;enableStandardItemLighting()V", shift = At.Shift.AFTER, ordinal = 1), cancellable = true)
    public void sodium$renderTileEntities(Entity entity, ICamera camera, float partialTicks, CallbackInfo ci) {
        actinium$outlineRenderers.clear();
        actinium$multipassRenderers.clear();
        int pass = MinecraftForgeClient.getRenderPass();
        boolean shadow = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
        boolean renderBlockEntities = !shadow || InternalShadowRenderingState.shouldRenderShadowBlockEntities();

        // The deferred overlay auras are captured during the entity loop above and replayed here, after
        // every entity and before the block entities, so they composite over all opaque geometry.
        DeferredEntityOverlay.renderAll();

        if (renderBlockEntities) {
            this.renderer.renderBlockEntitiesInWorldPass(
                    new ActiniumWorldRenderer.TileEntityRenderContext(damagedBlocks, partialTicks), shadow);
        }

        /*
         * Normally, setTileEntities will be empty because we suppress vanilla chunk rendering. However, some mods
         * inject a custom renderer into the set. So we render any TE we find in it.
         * https://github.com/pau101/Fairy-Lights/blob/8a92f770d69be6fa164d24d7a023d828249423bb/src/main/java/com/pau101/fairylights/client/ClientProxy.java#L203
         */
        if (renderBlockEntities) {
            synchronized(this.setTileEntities) {
                if (!this.setTileEntities.isEmpty()) {
                    long setBlockEntityStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
                    TileEntityGlStateGuard.push();
                    try {
                        TileEntityRendererDispatcher.instance.preDrawBatch();
                        try {
                            for (var te : this.setTileEntities) {
                                if (te.shouldRenderInPass(pass)) {
                                    TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                                }
                            }
                        } finally {
                            // Same leak guard as ActiniumWorldRenderer.renderBlockEntities.
                            TileEntityGlStateGuard.restoreForBatch();
                            TileEntityRendererDispatcher.instance.drawBatch(pass);
                        }
                    } finally {
                        TileEntityGlStateGuard.pop();
                    }
                    RenderDebugHooksHolder.recordRenderGlobalStageTiming("block-entities-set", pass, setBlockEntityStartNanos);
                }
            }
        }

        MmceControllerRenderCompat.finishBlockEntityPass(pass);
        this.mc.entityRenderer.disableLightmap();
        this.mc.profiler.endSection();
        ci.cancel();
    }

    private void actinium$beginIrisTranslucents(WorldRenderingPipeline pipeline, float partialTicks) {
        MinecraftFramebufferHelper.restoreMinecraftFramebufferBuffers();
        RenderDebugHooksHolder.logWorldPassState("before-begin-hand", pipeline.getPhase().name(), "translucent-prelude");
        pipeline.beginHand();
        RenderDebugHooksHolder.logWorldPassState("after-begin-hand", pipeline.getPhase().name(), "translucent-prelude");
        HandRenderer.INSTANCE.renderSolid(partialTicks, Camera.INSTANCE, this.mc.renderGlobal, pipeline);
        RenderDebugHooksHolder.logWorldPassState("after-hand-solid", pipeline.getPhase().name(), "translucent-prelude");
        this.mc.profiler.endStartSection("iris_pre_translucent");
        pipeline.beginTranslucents();
        // Deferred programs bind a different program per pass, so the entity and block entity batches
        // held back until after the deferred pass have to flush under the translucent program.
        ModelPartBatcher.INSTANCE.flushEntitiesAfterDeferred();
        TesrBatchRenderer.INSTANCE.flushAfterDeferred();
        RenderDebugHooksHolder.logWorldPassState("after-begin-translucents", pipeline.getPhase().name(), "translucent-prelude");
    }

    /**
     * @reason Replace the debug string
     * @author JellySquid
     */
    @Overwrite
    public String getDebugInfoRenders() {
        return this.renderer.getChunksDebugString();
    }

    private final EntityGatherer celeritas$entityGatherer = new EntityGatherer();

    private List<Entity>[] celeritas$collectedEntities;

    private final EntityRendererList actinium$outlineRenderers = EntityRendererList.create();
    private final EntityRendererList actinium$multipassRenderers = EntityRendererList.create();
    @Unique
    private final EntityPassOrder actinium$entityPassOrder = EntityPassOrder.create();
    @Unique
    private final DroppedItemLimiter actinium$droppedItems = DroppedItemLimiter.create();

    /** Keeps field initializers outside the constructor body identified by Mixin's line-range extractor. */
    public MixinRenderGlobal() {
    }

    /**
     * @author embeddedt
     * @reason reimplement entity render loop because vanilla's relies on the renderInfos list
     */
    @Inject(method = "renderEntities", at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/RenderGlobal;renderInfos:Ljava/util/List;", ordinal = 0))
    private void renderEntities(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci,
                                @Local(ordinal = 1) List<Entity> outlineEntityList,
                                @Local(ordinal = 2) List<Entity> multipassEntityList) {
        actinium$outlineRenderers.begin(outlineEntityList);
        actinium$multipassRenderers.begin(multipassEntityList);
        int pass = MinecraftForgeClient.getRenderPass();
        final boolean shadowPass = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
        final long outerViewId = shadowPass ? 0L : RenderWorldRecursionGuard.outerPassId();
        if (pass == 1 && !actinium$entityPassOrder.shouldRenderLatePassOne(outerViewId)) {
            return;
        }
        double renderViewX = renderViewEntity.prevPosX + (renderViewEntity.posX - renderViewEntity.prevPosX) * partialTicks;
        double renderViewY = renderViewEntity.prevPosY + (renderViewEntity.posY - renderViewEntity.prevPosY) * partialTicks;
        double renderViewZ = renderViewEntity.prevPosZ + (renderViewEntity.posZ - renderViewEntity.prevPosZ) * partialTicks;
        long entityGatherStart = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
        if (pass == 0 || celeritas$collectedEntities == null) {
            celeritas$entityGatherer.clear();
            celeritas$collectedEntities = celeritas$entityGatherer.getLoadedEntityList(world);
        }
        RenderDebugHooksHolder.recordRenderGlobalStageTiming("entities-gather", pass, entityGatherStart);
        Entity.setRenderDistanceWeight(MathHelper.clamp((double)this.mc.gameSettings.renderDistanceChunks / 8.0D, 1.0D, 2.5D) * 1);
        final boolean isSleeping = renderViewEntity instanceof EntityLivingBase living && living.isPlayerSleeping();
        actinium$renderEntityPass(
            pass,
            celeritas$collectedEntities[pass],
            renderViewEntity,
            camera,
            partialTicks,
            renderViewX,
            renderViewY,
            renderViewZ,
            shadowPass,
            isSleeping,
            outlineEntityList,
            multipassEntityList
        );
        if (pass == 0
            && !shadowPass
            && celeritas$collectedEntities.length > 1
            && !celeritas$collectedEntities[1].isEmpty()
            && actinium$shouldRenderPassOneEntitiesBeforeDeferred()
            && actinium$entityPassOrder.claimEarlyPassOne(outerViewId)) {
            TileEntityGlStateGuard.push();
            ForgeHooksClient.setRenderPass(1);
            try {
                GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
                GlStateManager.disableBlend();
                GlStateManager.depthMask(true);
                actinium$renderEntityPass(
                    1,
                    celeritas$collectedEntities[1],
                    renderViewEntity,
                    camera,
                    partialTicks,
                    renderViewX,
                    renderViewY,
                    renderViewZ,
                    false,
                    isSleeping,
                    outlineEntityList,
                    multipassEntityList
                );
            } finally {
                ForgeHooksClient.setRenderPass(0);
                TileEntityGlStateGuard.pop();
            }
        }
    }

    @Unique
    private static boolean actinium$shouldRenderPassOneEntitiesBeforeDeferred() {
        if (!Iris.enabled || !IrisApiV0Impl.INSTANCE.isShaderPackInUse()) {
            return false;
        }
        WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline != null && pipeline.shouldRenderPassOneEntitiesBeforeDeferred();
    }

    @Unique
    private void actinium$renderEntityPass(int pass, List<Entity> entities, Entity renderViewEntity, ICamera camera,
                                           float partialTicks, double renderViewX, double renderViewY,
                                           double renderViewZ, boolean shadowPass, boolean isSleeping,
                                           List<Entity> outlineEntityList, List<Entity> multipassEntityList) {
        EntityPlayerSP player = this.mc.player;
        BlockPos.MutableBlockPos entityBlockPos = new BlockPos.MutableBlockPos();
        ActiniumWorldRenderer worldRenderer = ActiniumWorldRenderer.instance();
        long viewId = RenderWorldRecursionGuard.outerPassId();
        boolean limitItems = viewId != 0 && !shadowPass && !(camera instanceof PortalViewportProvider);
        if (limitItems) {
            this.actinium$droppedItems.beginView(viewId, ActiniumRuntime.options().performance.droppedItemLimit);
        }
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.enableTexture2D();
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES);
        GbufferPrograms.beginEntityLoop();
        long entitiesStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
        long renderCallNanos = 0L;
        int checkedEntities = 0;
        int frustumCheckedEntities = 0;
        int frustumAcceptedEntities = 0;
        int visibleEntities = 0;
        int renderedEntities = 0;
        int outlinedEntities = 0;
        int multipassEntities = 0;
        final EntityRendererSelection rendererSelection =
            ((RenderManagerRendererAccess) this.renderManager).actinium$rendererSelection();
        try {
            for (Entity entity : entities) {
                checkedEntities++;
                if (!EntityVisibility.isShadowVisible(entity, renderViewEntity, player, shadowPass)) {
                    continue;
                }

                frustumCheckedEntities++;
                final Render<Entity> entityRenderer = this.renderManager.getEntityRenderObject(entity);
                final int rendererScope = rendererSelection.begin(entity, entityRenderer);
                try {
                    if (!this.renderManager.shouldRender(entity, camera, renderViewX, renderViewY, renderViewZ)
                        && !entity.isRidingOrBeingRiddenBy(player)) {
                        continue;
                    }

                    frustumAcceptedEntities++;
                    if (!worldRenderer.isEntityVisible(entity)) {
                        continue;
                    }
                    visibleEntities++;

                    if ((entity != renderViewEntity || this.mc.gameSettings.thirdPersonView != 0 || isSleeping)
                            && (this.world.isOutsideBuildHeight(entityBlockPos.setPos(entity)) || this.world.isBlockLoaded(entityBlockPos)))
                    {
                        if (limitItems && entity instanceof EntityItem && !this.actinium$droppedItems.shouldRender(
                                entity.getEntityId(), entity.getDistanceSq(renderViewX, renderViewY, renderViewZ))) {
                            continue;
                        }
                        ++this.countEntitiesRendered;
                        long renderCallStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
                        if (!EntityShadowReplay.replay(this.renderManager, entity, partialTicks, pass)) {
                            EntityRenderCalls.renderStatic(this.renderManager, entity, partialTicks, false);
                        }
                        if (renderCallStartNanos != 0L) {
                            renderCallNanos += System.nanoTime() - renderCallStartNanos;
                        }
                        renderedEntities++;

                        if (pass == 0 && this.isOutlineActive(entity, renderViewEntity, camera))
                        {
                            outlineEntityList.add(entity);
                            actinium$outlineRenderers.add(entityRenderer);
                            outlinedEntities++;
                        }

                        if (this.renderManager.isRenderMultipass(entity)) {
                            multipassEntityList.add(entity);
                            actinium$multipassRenderers.add(entityRenderer);
                            multipassEntities++;
                        }
                    }
                } finally {
                    rendererSelection.end(rendererScope);
                }
            }
        } finally {
            GbufferPrograms.endEntityLoop();
            ModelPartBatcher.INSTANCE.flush();
            RenderDebugHooksHolder.recordRenderGlobalStageTiming("entities", pass, entitiesStartNanos);
            RenderDebugHooksHolder.recordRenderGlobalCounterTiming(
                    "entities-loop-total",
                    pass,
                    entitiesStartNanos == 0L ? 0L : System.nanoTime() - entitiesStartNanos,
                    checkedEntities,
                    visibleEntities,
                    renderedEntities,
                    outlinedEntities,
                    multipassEntities
            );
            RenderDebugHooksHolder.recordRenderGlobalCounterTiming(
                "entities-frustum", pass, 0L, frustumCheckedEntities, frustumAcceptedEntities, 0, 0, 0);
            RenderDebugHooksHolder.recordRenderGlobalCounterTiming(
                "entities-terrain-culling", pass, 0L, frustumAcceptedEntities, visibleEntities, 0, 0, 0);
            RenderDebugHooksHolder.recordRenderGlobalCounterTiming(
                    "entities-render-call",
                    pass,
                    renderCallNanos,
                    checkedEntities,
                    visibleEntities,
                    renderedEntities,
                    outlinedEntities,
                    multipassEntities
            );
        }
    }

}
