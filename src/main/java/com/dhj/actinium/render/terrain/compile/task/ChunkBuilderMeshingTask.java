package com.dhj.actinium.render.terrain.compile.task;

import com.dhj.actinium.compat.architecturecraft.ArchitectureCraftCompat;
import com.dhj.actinium.compat.componentmodelhider.ComponentModelHiderCompat;
import com.dhj.actinium.compat.ctm.CtmLayerCompat;
import com.dhj.actinium.compat.farmersfuturedelight.FarmersFutureDelightCompat;
import com.dhj.actinium.compat.fluidlogged.FluidloggedCompat;
import com.dhj.actinium.compat.snowrealmagic.SnowRealMagicCompat;
import com.dhj.actinium.render.terrain.InvalidFluidRenderState;
import com.dhj.actinium.render.terrain.compile.ChunkBufferBuilder;
import com.dhj.actinium.render.terrain.compile.VintageChunkBuildContext;
import com.dhj.actinium.render.terrain.deferred.DeferredBlock;
import com.dhj.actinium.render.terrain.deferred.DeferredMeshScheduler;
import com.dhj.actinium.render.terrain.deferred.DeferredSectionMesh;
import com.dhj.actinium.render.terrain.deferred.DeferredSectionMesh.DeferredCapture;
import com.dhj.actinium.rendering.BlockRenderSafetyRegistry;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.world.WorldSlice;
import com.dhj.actinium.world.cloned.ActiniumBlockAccess;
import com.dhj.actinium.world.cloned.ChunkRenderContext;
import com.dhj.actinium.world.cloned.DeferredSlice;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.api.shader.BlockRenderLayer;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import dhj.embeddedt.embeddium.impl.asm.ProxyClassGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildBuffers;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionVisibilityBuilder;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.crash.CrashReport;
import net.minecraft.crash.CrashReportCategory;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.ReportedException;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.fluids.BlockFluidClassic;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import net.minecraftforge.client.MinecraftForgeClient;
import com.dhj.actinium.render.terrain.compile.pipeline.TerrainPackGeometry;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds one section mesh.
 *
 * The worker scans configured blocks and applies any additional capture mask from the admitted work.
 */
public class ChunkBuilderMeshingTask extends ChunkBuilderTask<ChunkBuildOutput> implements DeferredSectionMesh.Handler {
    private static final ProxyClassGenerator<WorldSlice, ActiniumBlockAccess> WORLD_SLICE_LOCAL_GENERATOR = new ProxyClassGenerator<>(WorldSlice.class, "WorldSliceLocal", ActiniumBlockAccess.class);

    /** Byte length of one vertex of the vanilla block format, used to bound a capture to the block that produced it. */
    private static final int VANILLA_BLOCK_VERTEX_SIZE = DefaultVertexFormats.BLOCK.getSize();

    private static final int VERTICES_PER_QUAD = 4;

    /** Pass mask of a deferred block whose layers the render thread decides, one bit per vanilla layer. */
    private static final int ALL_RENDER_LAYERS_MASK = (1 << VintageChunkBuildContext.LAYERS.length) - 1;

    private final RenderSection render;
    private final int buildTime;
    private final Vector3d camera;
    private final ChunkRenderContext renderContext;
    private final boolean rasterOcclusion;

    /**
     * Context the render-thread capture renders with. It belongs to the section manager and is never
     * the context a build thread runs its tasks on, so a capture cannot share state with the build
     * that handed the mesh over or with the next build on that thread.
     */
    private final VintageChunkBuildContext captureContext;

    private DeferredMeshScheduler scheduler;
    private boolean important;
    private Runnable retryTask;

    /** Cancellation token of the build that handed a mesh over, or {@code null} before the handoff. */
    @Nullable
    private CancellationToken handoffToken;
    @Nullable
    private DeferredSectionMesh terrainHandoff;

    /** Blocks of this section that need the render thread, in the order the scan found them. */
    private final ObjectArrayList<DeferredRender> deferredRenders = new ObjectArrayList<>();

    /** Vertex count of every render layer before one captured fluid render; reused per block. */
    private final int[] captureStartVertices = new int[VintageChunkBuildContext.LAYERS.length];

    /** Render data of the build this task produced; kept until a handed-off mesh is finished. */
    @Nullable
    private MinecraftBuiltRenderSectionData<TextureAtlasSprite, TileEntity> renderData;

    public ChunkBuilderMeshingTask(RenderSection render, ChunkRenderContext context, int time, Vector3d camera,
                                   boolean rasterOcclusion, VintageChunkBuildContext captureContext) {
        this.render = render;
        this.buildTime = time;
        this.camera = camera;
        this.renderContext = context;
        this.rasterOcclusion = rasterOcclusion;
        this.captureContext = captureContext;
    }

    /**
     * Binds the deferred meshing pipeline to this build.
     *
     * @param scheduler scheduler that owns the pooled buffers and slices of the handoff
     * @param important whether the section update that created this task was important
     */
    public void bindScheduler(DeferredMeshScheduler scheduler, boolean important, Runnable retryTask) {
        this.scheduler = scheduler;
        this.important = important;
        this.retryTask = retryTask;
    }

    /**
     * Releases the section snapshot of a build that was cancelled before it could start. Idempotent,
     * and a no-op once {@code copyData} handed the snapshot to the build context's slice, which is
     * why a started build does not need this call.
     */
    @Override
    public void releaseUnstartedContext() {
        this.renderContext.release();
    }

    @Override
    public void retryLater(DeferredSectionMesh mesh) {
        mesh.token.setCancelled();
        this.retryTask.run();
    }

    @Override
    public RenderSection captureSection() { return render; }

    @Override
    public boolean captureDeferred() { return handoffToken != null; }

    @Override
    public void publishTerrainHandoff() {
        DeferredSectionMesh mesh = this.terrainHandoff;
        if (mesh != null) {
            this.scheduler.submit(mesh);
            this.terrainHandoff = null;
        }
    }

    @Override
    public void abortTerrainHandoff(Throwable failure) {
        DeferredSectionMesh mesh = this.terrainHandoff;
        if (mesh != null) {
            this.terrainHandoff = null;
            this.handoffToken = null;
            this.scheduler.releaseUnsubmitted(mesh, failure);
        }
    }

    @Override
    public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken cancellationToken) {
        long start = System.nanoTime();
        VintageChunkBuildContext buildContext;
        WorldSlice worldSlice;
        try {
            buildContext = (VintageChunkBuildContext) context;
            worldSlice = buildContext.getWorldSlice();
            worldSlice.copyData(this.renderContext);
        } catch (RuntimeException | Error failure) {
            try {
                this.renderContext.release();
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            throw failure;
        }

        MinecraftBuiltRenderSectionData<TextureAtlasSprite, TileEntity> renderData = new MinecraftBuiltRenderSectionData<>();
        this.renderData = renderData;
        this.deferredRenders.clear();

        SectionVisibilityBuilder occluder = new SectionVisibilityBuilder();

        int minX = this.render.getOriginX();
        int minY = this.render.getOriginY();
        int minZ = this.render.getOriginZ();

        int maxX = minX + 16;
        int maxY = minY + 16;
        int maxZ = minZ + 16;

        BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos(minX, minY, minZ);
        var slice = WORLD_SLICE_LOCAL_GENERATOR.generateWrapper(worldSlice);

        var dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
        ShaderProvider provider = ShaderProviderHolder.getProvider();
        Map<Block, BlockRenderLayer> blockTypeIds =
                provider != null && provider.isShadersEnabled() ? provider.getBlockTypeIds() : null;

        boolean handoff = this.prepareHandoff(buildContext, worldSlice, minX, minY, minZ);
        long[] deferredMask = buildContext.getDeferredMask();
        ChunkBuildBuffers buffers = buildContext.buffers;
        ChunkBuildBuffers handoffBuffers = null;
        int deferredLayerCount = 0;

        if (handoff) {
            handoffBuffers = Objects.requireNonNull(this.scheduler, "Deferred meshing scheduler").acquireBuffers();
            buildContext.setHandoffBuffers(handoffBuffers);
            buffers = handoffBuffers;
        }

        ChunkBuildOutput output = null;
        Throwable buildFailure = null;
        try {
            buffers.init(renderData, this.render.getSectionIndex());

            buildContext.setupTranslation(minX, minY, minZ);

            // The Component Model Hider skips hidden blocks from inside the vanilla chunk rebuild, which
            // this mesher replaces. Arm its culling hooks for the whole build and skip the hidden blocks
            // below (see ComponentModelHiderCompat).
            ComponentModelHiderCompat.beginBuild();

            try {
                for (int y = minY; y < maxY; y++) {
                    if (cancellationToken.isCancelled()) {
                        return null;
                    }

                    for (int z = minZ; z < maxZ; z++) {
                        for (int x = minX; x < maxX; x++) {
                            blockPos.setPos(x, y, z);

                            IBlockState blockState = slice.getBlockState(blockPos);
                            var block = blockState.getBlock();

                            if (block == Blocks.AIR) {
                                continue;
                            }

                            // A hidden block emits no geometry in vanilla either: the hider's redirect
                            // replaces the renderBlock call and nothing else. The occlusion marking below
                            // deliberately still covers it, because vanilla's VisGraph#setOpaqueCube call
                            // sat outside the redirected call and kept a hidden block occluding.
                            boolean hidden = ComponentModelHiderCompat.isHidden(blockPos);

                            if (this.rasterOcclusion) {
                                occluder.markRenderable(x, y, z);
                            }

                            if (block.hasTileEntity(blockState)) {
                                TileEntity tileEntity = slice.getTileEntity(blockPos);
                                if (tileEntity != null) {
                                    TileEntitySpecialRenderer<TileEntity> tesr = TileEntityRendererDispatcher.instance.getRenderer(tileEntity);

                                    if (tesr != null) {
                                        (tesr.isGlobalRenderer(tileEntity) ? renderData.globalBlockEntities : renderData.culledBlockEntities).add(tileEntity);
                                    }
                                }
                            }

                            buildContext.getBlockRenderer().resetSharedState();

                            boolean canRenderOffThread = !handoff || !isDeferred(deferredMask, x, y, z);
                            int deferredPasses = 0;
                            Material deferredMaterial = null;

                            if (!hidden) {
                                BlockRenderLayer shaderLayerOverride = blockTypeIds != null ? blockTypeIds.get(block) : null;

                                if (!canRenderOffThread) {
                                    if (shaderLayerOverride != null) {
                                        net.minecraft.util.BlockRenderLayer layer = shaderLayerOverride.toVanillaLayer();
                                        deferredPasses = 1 << layer.ordinal();
                                        deferredMaterial = DeferredBlock.shaderLayerMaterial(
                                                buffers.getRenderPassConfiguration(), shaderLayerOverride);
                                    } else {
                                        deferredPasses = ALL_RENDER_LAYERS_MASK;
                                    }
                                } else if (shaderLayerOverride != null) {
                                    net.minecraft.util.BlockRenderLayer layer = shaderLayerOverride.toVanillaLayer();
                                    this.renderBlockLayer(block, blockState, blockPos, slice, layer, true, buildContext);
                                } else {
                                    for (net.minecraft.util.BlockRenderLayer layer : VintageChunkBuildContext.LAYERS) {
                                        this.renderBlockLayer(block, blockState, blockPos, slice, layer, false, buildContext);
                                    }
                                }
                            }

                            if (!canRenderOffThread) {
                                // A hidden host can still supply fluid geometry on the render thread.
                                if (deferredPasses != 0 || (FluidloggedCompat.IS_LOADED
                                        && FluidloggedCompat.getStoredFluidBlock(slice, x, y, z) != null)) {
                                    this.deferredRenders.add(new DeferredRender(
                                            new DeferredBlock(x, y, z, block, deferredPasses, deferredMaterial),
                                            blockState));
                                    deferredLayerCount += Integer.bitCount(deferredPasses);
                                }
                            } else if (FluidloggedCompat.IS_LOADED) {
                                FluidloggedCompat.renderFluidState(slice, blockPos, blockState, buildContext, dispatcher);
                            }

                            if (blockState.isOpaqueCube()) {
                                occluder.markOpaque(x, y, z);
                            }
                        }
                    }
                }
            } catch (ReportedException ex) {
                // Propagate existing crashes (add context)
                throw fillCrashInfo(ex.getCrashReport(), slice, blockPos);
            } catch (Throwable ex) {
                // Create a new crash report for other exceptions (e.g. thrown in getQuads)
                throw fillCrashInfo(CrashReport.makeCrashReport(ex, "Encountered exception while building chunk meshes"), slice, blockPos);
            } finally {
                ComponentModelHiderCompat.endBuild();
            }

            buildContext.convertVanillaDataToCeleritasData(buffers);

            if (this.rasterOcclusion) {
                renderData.occluderBoxes = occluder.computeOccluderBoxes();
            }
            renderData.visibilityData = occluder.computeVisibilityEncoding();

            if (cancellationToken.isCancelled()) {
                return null;
            }

            // The mask is conservative. Only an actual deferred render transfers the snapshot and scratch buffers.
            if (!this.deferredRenders.isEmpty()) {
                DeferredSectionMesh mesh = this.createHandoffMesh(buildContext, buffers, cancellationToken,
                        System.nanoTime() - start, deferredLayerCount);
                handoffBuffers = null;
                if (this.terrainTask() != null) {
                    this.terrainHandoff = mesh;
                } else {
                    DeferredMeshScheduler scheduler = Objects.requireNonNull(this.scheduler, "Deferred meshing scheduler");
                    try {
                        scheduler.submit(mesh);
                    } catch (RuntimeException | Error failure) {
                        this.handoffToken = null;
                        scheduler.releaseUnsubmitted(mesh, failure);
                        throw failure;
                    }
                }
                return null;
            }

            output = this.finalizeSection(buffers, renderData);
            return output;
        } catch (RuntimeException | Error failure) {
            buildFailure = failure;
            throw failure;
        } finally {
            buildContext.setHandoffBuffers(null);

            if (handoffBuffers != null) {
                try {
                    Objects.requireNonNull(this.scheduler, "Deferred meshing scheduler").releaseBuffers(handoffBuffers);
                } catch (RuntimeException | Error cleanup) {
                    if (buildFailure != null) {
                        if (buildFailure != cleanup) buildFailure.addSuppressed(cleanup);
                    } else {
                        // A direct completion owns independent mesh allocations, even if returning its scratch fails.
                        if (output != null) {
                            try {
                                output.delete();
                            } catch (RuntimeException | Error discardFailure) {
                                if (discardFailure != cleanup) cleanup.addSuppressed(discardFailure);
                            }
                        }
                        throw cleanup;
                    }
                }
            }
        }
    }

    /** {@return whether this build must hand its deferred blocks to the render thread} */
    private boolean prepareHandoff(VintageChunkBuildContext buildContext, WorldSlice worldSlice,
                                   int minX, int minY, int minZ) {
        if (this.scheduler == null || Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            return false;
        }

        TerrainTask terrainTask = this.terrainTask();
        boolean configuredDeferred = BlockRenderSafetyRegistry.hasDeferredBlocks();
        if (!configuredDeferred && terrainTask == null) {
            return false;
        }

        long[] mask = buildContext.getDeferredMask();
        boolean deferred = false;
        if (configuredDeferred) {
            SectionBlockLookup fluidBlocks = FluidloggedCompat.IS_LOADED
                    ? (x, y, z) -> FluidloggedCompat.getStoredFluidBlock(worldSlice, x, y, z)
                    : null;
            deferred = prescanDeferred((x, y, z) -> worldSlice.getBlockState(x, y, z).getBlock(), fluidBlocks,
                    minX, minY, minZ, mask);
        } else {
            Arrays.fill(mask, 0L);
        }

        if (terrainTask == null) {
            return deferred;
        }
        TerrainWork work = terrainTask.work();
        if (!deferred) return work.deferBlocks(mask, false, worldSlice.confirmedBaseAir());
        long[] required = buildContext.saveDeferredMask();
        work.deferBlocks(mask, true, worldSlice.confirmedBaseAir());
        for (int i = 0; i < mask.length; i++) mask[i] |= required[i];
        return true;
    }

    /** Keeps build-thread and deferred rendering on the same layer and validation rules. */
    private boolean renderBlockLayer(Block block, IBlockState blockState, BlockPos blockPos,
                                     ActiniumBlockAccess slice, net.minecraft.util.BlockRenderLayer layer,
                                     boolean shaderLayerOverride, VintageChunkBuildContext buildContext) {
        if (block instanceof BlockFluidClassic && InvalidFluidRenderState.shouldSkip(blockState, slice, blockPos)) {
            return false;
        }

        if (shaderLayerOverride) {
            BlockRendererDispatcher dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
            ForgeHooksClient.setRenderLayer(layer);
            if (blockState.getRenderType() == EnumBlockRenderType.MODEL
                    && CtmLayerCompat.requiresSourceLayers(blockState, slice, blockPos, layer)) {
                CtmLayerCompat.renderSourceLayers(blockState,
                        () -> this.renderThroughDispatcher(dispatcher, blockState, blockPos, slice, layer, false, buildContext));
                return true;
            }

            if (blockState.getRenderType() == EnumBlockRenderType.MODEL && TerrainPackGeometry.capture() != null) {
                var previous = MinecraftForgeClient.getRenderLayer();
                boolean renderedSource = false;
                try {
                    for (var source : VintageChunkBuildContext.LAYERS) {
                        ForgeHooksClient.setRenderLayer(source);
                        if (block.canRenderInLayer(blockState, source)) {
                            this.renderThroughDispatcher(dispatcher, blockState, blockPos, slice, layer, false, buildContext);
                            renderedSource = true;
                        }
                    }
                } finally {
                    ForgeHooksClient.setRenderLayer(previous);
                }
                if (renderedSource) {
                    return true;
                }
            }

            block.canRenderInLayer(blockState, layer);

            if (blockState.getRenderType() == EnumBlockRenderType.MODEL && ActiniumRuntime.options().performance.useFastBlockRenderer
                    && !SnowRealMagicCompat.shouldForceVanillaRender(block)
                    && !ArchitectureCraftCompat.shouldForceVanillaRender(block)) {
                buildContext.getBlockRenderer().renderBlock(blockState, blockPos, slice, layer, false);
                return true;
            }

            this.renderThroughDispatcher(dispatcher, blockState, blockPos, slice, layer, false, buildContext);
            return true;
        }

        if (!block.canRenderInLayer(blockState, layer)
                && !FarmersFutureDelightCompat.shouldForceTranslucentLayer(blockState, layer)) {
            return false;
        }

        ForgeHooksClient.setRenderLayer(layer);
        this.renderThroughDispatcher(Minecraft.getMinecraft().getBlockRendererDispatcher(), blockState, blockPos, slice,
                layer, true, buildContext);
        return true;
    }

    private void renderThroughDispatcher(BlockRendererDispatcher dispatcher, IBlockState blockState, BlockPos blockPos,
                                         ActiniumBlockAccess slice, net.minecraft.util.BlockRenderLayer outputLayer,
                                         boolean allowRenderPassOptimization, VintageChunkBuildContext buildContext) {
        var buffer = (ChunkBufferBuilder) buildContext.getBufferForLayer(outputLayer);
        boolean previousOptimization = buffer.isAllowRenderPassOptimization();
        buffer.setAllowRenderPassOptimization(allowRenderPassOptimization);
        try {
            buildContext.beginVanillaBlockRender(buffer, blockPos, blockState, outputLayer);
            try {
                dispatcher.renderBlock(blockState, blockPos, slice, buffer);
            } finally {
                buildContext.endVanillaRender(buffer);
            }
        } finally {
            buffer.setAllowRenderPassOptimization(previousOptimization);
        }
    }

    /** Provides the host or stored fluid block from the section snapshot. */
    @FunctionalInterface
    interface SectionBlockLookup {
        /** Returns the block at these world coordinates, or null for an absent stored fluid. */
        @Nullable Block getBlock(int x, int y, int z);
    }

    /** Marks cells where either rendering path requires the render thread. */
    static boolean prescanDeferred(SectionBlockLookup hosts, @Nullable SectionBlockLookup fluids,
                                   int minX, int minY, int minZ, long[] mask) {
        Arrays.fill(mask, 0L);

        boolean anyDeferred = false;

        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    Block block = hosts.getBlock(minX + x, minY + y, minZ + z);
                    if (block == Blocks.AIR) continue;

                    if (BlockRenderSafetyRegistry.canRenderOffThread(block)) {
                        Block fluid = fluids == null ? null : fluids.getBlock(minX + x, minY + y, minZ + z);
                        if (fluid == null || BlockRenderSafetyRegistry.canRenderOffThread(fluid)) continue;
                    }

                    int bit = (y << 8) | (z << 4) | x;
                    mask[bit >>> 6] |= 1L << bit;
                    anyDeferred = true;
                }
            }
        }

        return anyDeferred;
    }

    static boolean isDeferred(long[] mask, int x, int y, int z) {
        int bit = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
        return (mask[bit >>> 6] & (1L << bit)) != 0;
    }

    /** Moves the section snapshot of a build thread's context into a mesh and returns that mesh. */
    private DeferredSectionMesh createHandoffMesh(VintageChunkBuildContext buildContext, ChunkBuildBuffers buffers,
                                                  CancellationToken cancellationToken, long workerNanos,
                                                  int deferredLayerCount) {
        DeferredMeshScheduler scheduler = Objects.requireNonNull(this.scheduler, "Deferred meshing scheduler");
        DeferredSlice snapshot = buildContext.swapWorldSlice(scheduler.acquireSlice());
        long priority = (long) this.render.getSquaredDistanceFromBlockCenter(
                (int) Math.floor(this.camera.x), (int) Math.floor(this.camera.y), (int) Math.floor(this.camera.z));

        this.handoffToken = cancellationToken;

        boolean blocking = this.important || this.terrainTask() != null && this.terrainTask().blocking();
        return new DeferredSectionMesh(this, cancellationToken, buffers, snapshot, blocking, priority, workerNanos,
                this.deferredRenders.size(), deferredLayerCount);
    }

    /** {@return whether this mesh must be dropped instead of being captured or finished} */
    @Override
    public boolean isObsolete() {
        CancellationToken token = Objects.requireNonNull(this.handoffToken, "Handoff token");
        return token.isCancelled() || this.render.isDisposed()
            || this.terrainTask() == null && this.render.getLastBuiltFrame() > this.buildTime;
    }

    /**
     * Renders the deferred blocks of {@code mesh} into its capture. Runs on the render thread with the
     * capture context, which renders from the same snapshot the build thread scanned.
     */
    @Override
    @Nullable
    public ChunkJobResult<ChunkBuildOutput> captureDeferred(DeferredSectionMesh mesh) {
        long start = System.nanoTime();
        DeferredSlice slice = mesh.slice;
        DeferredCapture capture = Objects.requireNonNull(mesh.capture, "Deferred capture");
        VintageChunkBuildContext buildContext = this.captureContext;

        int minX = this.render.getOriginX();
        int minY = this.render.getOriginY();
        int minZ = this.render.getOriginZ();

        BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos(minX, minY, minZ);
        DeferredSlice previousSlice = buildContext.swapWorldSlice(slice);

        try {
            buildContext.setupTranslation(minX, minY, minZ);
            buildContext.setHandoffBuffers(mesh.buffers);

            // The hider's gate is thread-local and the capture runs on another thread than the scan,
            // so it has to be armed around the deferred renders as well.
            ComponentModelHiderCompat.beginBuild();

            try {
                var startVertices = new int[VintageChunkBuildContext.LAYERS.length];
                final var deferredRendersSize = this.deferredRenders.size();
                final Object[] deferredRendersArray = this.deferredRenders.elements();
                for (int index = 0; index < deferredRendersSize; index++) {
                    DeferredRender deferred = (DeferredRender) deferredRendersArray[index];
                    DeferredBlock block = deferred.block();
                    blockPos.setPos(block.x(), block.y(), block.z());
                    buildContext.getBlockRenderer().resetSharedState();

                    for (int pass = 0; pass < startVertices.length; pass++) {
                        startVertices[pass] = buildContext.getExistingVertexCount(VintageChunkBuildContext.LAYERS[pass]);
                    }
                    for (int pass = 0; pass < VintageChunkBuildContext.LAYERS.length; pass++) {
                        if ((block.passMask() & (1 << pass)) == 0) {
                            continue;
                        }

                        net.minecraft.util.BlockRenderLayer layer = VintageChunkBuildContext.LAYERS[pass];
                        this.renderBlockLayer(block.block(), deferred.state(), blockPos, slice, layer,
                                block.isShaderPackOverride(), buildContext);
                    }
                    for (int pass = 0; pass < startVertices.length; pass++) {
                        var layer = VintageChunkBuildContext.LAYERS[pass];
                        if (buildContext.getExistingVertexCount(layer) != startVertices[pass]) {
                            this.captureLayer(capture, buildContext, block, layer, startVertices[pass]);
                        }
                    }

                    if (FluidloggedCompat.IS_LOADED) {
                        this.captureFluidRender(capture, buildContext, slice, blockPos, deferred.state());
                    }
                }
            } finally {
                ComponentModelHiderCompat.endBuild();
            }

            return null;
        } catch (ReportedException ex) {
            return new ChunkJobResult.Failure<>(fillCrashInfo(ex.getCrashReport(), slice, blockPos));
        } catch (Throwable ex) {
            return new ChunkJobResult.Failure<>(fillCrashInfo(
                    CrashReport.makeCrashReport(ex, "Encountered exception while capturing deferred chunk meshes"),
                    slice, blockPos));
        } finally {
            try {
                buildContext.setHandoffBuffers(null);
                buildContext.discardVanillaBuffers();
                buildContext.swapWorldSlice(previousSlice);
            } finally {
                mesh.mainNanos = System.nanoTime() - start;
            }
        }
    }

    /** Stores the vertices one captured block render appended to {@code layer} in the mesh's capture. */
    private void captureLayer(DeferredCapture capture, VintageChunkBuildContext buildContext,
                              @Nullable DeferredBlock block, net.minecraft.util.BlockRenderLayer layer,
                              int startVertex) {
        BufferBuilder buffer = buildContext.getBufferForLayer(layer);
        int vertexCount = buffer.getVertexCount() - startVertex;
        List<VanillaQuadContext> quadContexts = consumeQuadContexts(buffer);

        if (vertexCount == 0) {
            if (!quadContexts.isEmpty()) {
                throw new IllegalStateException("Captured no " + layer + " vertices but " + quadContexts.size() + " quad contexts");
            }
            return;
        }

        Material layerMaterial = buildContext.getRenderBuffers().getRenderPassConfiguration()
                .getMaterialForRenderType(layer);
        DeferredBlock layerOverride = block != null && (block.passMask() & (1 << layer.ordinal())) != 0 ? block : null;
        capture.add(DeferredBlock.captureMaterial(layerOverride, layerMaterial), layer,
                vanillaBytes(buffer, startVertex, vertexCount), quadContexts);
    }

    /** Captures the Fluidlogged fluid of one deferred block, which renders through the same buffers. */
    private void captureFluidRender(DeferredCapture capture, VintageChunkBuildContext buildContext, DeferredSlice slice,
                                    BlockPos pos, IBlockState state) {
        int[] startVertices = this.captureStartVertices;

        for (int layer = 0; layer < startVertices.length; layer++) {
            startVertices[layer] = buildContext.getBufferForLayer(VintageChunkBuildContext.LAYERS[layer]).getVertexCount();
        }

        FluidloggedCompat.renderFluidState(slice, pos, state, buildContext, Minecraft.getMinecraft().getBlockRendererDispatcher());

        for (int layer = 0; layer < startVertices.length; layer++) {
            this.captureLayer(capture, buildContext, null, VintageChunkBuildContext.LAYERS[layer],
                    startVertices[layer]);
        }
    }

    private static List<VanillaQuadContext> consumeQuadContexts(BufferBuilder buffer) {
        return buffer instanceof BufferBuilderExtension extension
                ? extension.actinium$consumeQuadContexts()
                : List.of();
    }

    /** {@return a direct view of the vertices {@code [startVertex, startVertex + vertexCount)} of {@code buffer}} */
    private static ByteBuffer vanillaBytes(BufferBuilder buffer, int startVertex, int vertexCount) {
        int offset = startVertex * VANILLA_BLOCK_VERTEX_SIZE;
        int end = offset + vertexCount * VANILLA_BLOCK_VERTEX_SIZE;

        return buffer.getByteBuffer().duplicate().position(offset).limit(end).slice();
    }

    /**
     * Encodes the capture of {@code mesh} into the finished mesh. Runs on a build thread again, so the
     * captured vertices are re-encoded from the bounded views the capture stored.
     */
    @Override
    @Nullable
    public ChunkBuildOutput finishDeferred(DeferredSectionMesh mesh, ChunkBuildContext context) {
        VintageChunkBuildContext buildContext = (VintageChunkBuildContext) context;
        MinecraftBuiltRenderSectionData<TextureAtlasSprite, TileEntity> renderData =
                Objects.requireNonNull(this.renderData, "Render data of the handed-off build");
        ChunkBuildBuffers buffers = mesh.buffers;
        DeferredCapture capture = Objects.requireNonNull(mesh.capture, "Deferred capture");

        int minX = this.render.getOriginX();
        int minY = this.render.getOriginY();
        int minZ = this.render.getOriginZ();

        BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos(minX, minY, minZ);
        DeferredSlice slice = mesh.slice;
        DeferredSlice previousSlice = buildContext.swapWorldSlice(slice);

        try {
            buildContext.setupTranslation(minX, minY, minZ);

            for (int index = 0; index < capture.size(); index++) {
                DeferredCapture.Entry entry = capture.entry(index);
                requireCompleteEntry(entry);
                buildContext.copyBlockData(capture.view(entry), buffers, entry.material(), entry.layer(), entry.quadContexts());
            }

            return this.finalizeSection(buffers, renderData);
        } catch (ReportedException ex) {
            throw fillCrashInfo(ex.getCrashReport(), slice, blockPos);
        } catch (Throwable ex) {
            throw fillCrashInfo(CrashReport.makeCrashReport(ex, "Encountered exception while finishing deferred chunk meshes"),
                    slice, blockPos);
        } finally {
            buildContext.swapWorldSlice(previousSlice);
        }
    }

    /** Rejects a capture whose vertex bytes and shader quad metadata disagree, which would mislabel geometry. */
    private static void requireCompleteEntry(DeferredCapture.Entry entry) {
        int quadBytes = VANILLA_BLOCK_VERTEX_SIZE * VERTICES_PER_QUAD;
        int quads = entry.length() / quadBytes;

        if (entry.length() % quadBytes != 0 || entry.quadContexts().size() != quads) {
            throw new IllegalStateException("Captured " + entry.length() + " bytes of " + entry.layer()
                    + " geometry with " + entry.quadContexts().size() + " quad contexts instead of " + quads
                    + " quads of " + quadBytes + " bytes");
        }
    }

    private ChunkBuildOutput finalizeSection(ChunkBuildBuffers buffers,
                                             MinecraftBuiltRenderSectionData<TextureAtlasSprite, TileEntity> renderData) {
        int minX = this.render.getOriginX();
        int minY = this.render.getOriginY();
        int minZ = this.render.getOriginZ();

        Reference2ReferenceMap<TerrainRenderPass, BuiltSectionMeshParts> meshes = BuiltSectionMeshParts.groupFromBuildBuffers(
            buffers, (float) camera.x - minX, (float) camera.y - minY, (float) camera.z - minZ);
        try {
            if (!meshes.isEmpty()) renderData.hasBlockGeometry = true;
            return new ChunkBuildOutput(this.render, renderData, meshes, this.buildTime);
        } catch (RuntimeException | Error failure) {
            for (var mesh : meshes.values()) mesh.free();
            throw failure;
        }
    }

    private ReportedException fillCrashInfo(CrashReport report, IBlockAccess slice, BlockPos pos) {
        CrashReportCategory crashReportSection = report.makeCategory("Block being rendered");

        IBlockState state = null;
        try {
            state = slice.getBlockState(pos);
        } catch (Exception failure) {
            crashReportSection.addCrashSection("Failed to read the block state", failure);
        }
        CrashReportCategory.addBlockInfo(crashReportSection, pos, state);

        crashReportSection.addCrashSection("Chunk section", this.render);

        return new ReportedException(report);
    }

    /**
     * One block of this section that the render thread has to draw.
     *
     * @param block position, block, metadata and deferred passes reported by the scan
     * @param state the snapshot state the scan found, which the capture renders
     */
    private record DeferredRender(DeferredBlock block, IBlockState state) {
    }
}
