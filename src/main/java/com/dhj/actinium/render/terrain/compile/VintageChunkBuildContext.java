package com.dhj.actinium.render.terrain.compile;

import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.api.debug.RenderDebugHooksHolder;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import dhj.embeddedt.embeddium.api.shader.vertex.BlockRenderContext;
import dhj.embeddedt.embeddium.api.shader.vertex.ContextAwareChunkVertexEncoder;
import dhj.embeddedt.embeddium.api.shader.vertex.ExtendedDataHelper;
import lombok.Getter;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildBuffers;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.buffers.ChunkModelBuilder;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.util.QuadUtil;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.compat.architecturecraft.ArchitectureCraftCompat;
import com.dhj.actinium.compat.farmersfuturedelight.FarmersFutureDelightCompat;
import com.dhj.actinium.compat.snowrealmagic.SnowRealMagicCompat;
import com.dhj.actinium.texture.TextureMapExtension;
import com.dhj.actinium.world.WorldSlice;
import com.dhj.actinium.world.cloned.DeferredSlice;
import com.dhj.actinium.render.terrain.compile.light.LightDataCache;
import com.dhj.actinium.render.terrain.compile.pipeline.VintageBlockRenderer;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Map;

import static net.minecraft.block.material.Material.LAVA;
import static net.minecraft.block.material.Material.WATER;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

public class VintageChunkBuildContext extends ChunkBuildContext {
    public static final BlockRenderLayer[] LAYERS = BlockRenderLayer.values();
    private final TextureMapExtension textureAtlas;
    private final BufferBuilder[] worldRenderers = new BufferBuilder[LAYERS.length];
    private final boolean[] usedWorldRenderers = new boolean[LAYERS.length];
    @Getter
    private int offX, offY, offZ;
    @Getter
    private WorldSlice worldSlice;
    @Getter
    private final VintageBlockRenderer blockRenderer;
    private final RenderPassConfiguration<?> renderPassConfiguration;
    private final LightDataCache lightDataCache;
    private final boolean useRenderPassOptimization;
    private final boolean contextualMaterial;
    @Getter
    private final boolean writeStainedGlassDepth;
    private final BlockRenderContext vanillaBlockRenderContext = new BlockRenderContext();

    // Per-task buffers owned by the deferred scheduler while this context renders a captured block.
    // They never replace `buffers`: cleanup() still releases the context's own buffers.
    private ChunkBuildBuffers handoffBuffers;

    // Blocks of the section being built that a build thread may not mesh. The mask is written by the
    // scan of the build that owns this context and read again while it renders, so no per-build
    // allocation is needed.
    private final long[] deferredMask = new long[64];
    private long[] requiredDeferredMask;

    public VintageChunkBuildContext(WorldClient world, RenderPassConfiguration renderPassConfiguration) {
        super(renderPassConfiguration);
        this.renderPassConfiguration = renderPassConfiguration;
        this.worldSlice = new WorldSlice(world);
        this.lightDataCache = new LightDataCache(this.worldSlice);
        this.blockRenderer = new VintageBlockRenderer(this, lightDataCache);
        this.textureAtlas = (TextureMapExtension) Minecraft.getMinecraft().getTextureMapBlocks();
        this.useRenderPassOptimization = ActiniumRuntime.options().performance.useRenderPassOptimization;
        this.writeStainedGlassDepth = BlockRenderingSettings.INSTANCE.shouldWriteStainedGlassDepth();
        this.contextualMaterial = usesContextualMaterial(this.renderPassConfiguration);
    }

    static boolean usesContextualMaterial(RenderPassConfiguration<?> configuration) {
        return configuration.getAllKnownRenderPasses().anyMatch(VintageChunkBuildContext::usesBlockContext)
                || configuration.chunkRenderTypeToMaterialMap().values().stream().anyMatch(material -> usesBlockContext(material.pass))
                || usesBlockContext(configuration.defaultSolidMaterial().pass)
                || usesBlockContext(configuration.defaultCutoutMippedMaterial().pass)
                || usesBlockContext(configuration.defaultTranslucentMaterial().pass)
                || usesBlockContext(configuration.defaultFluidMaterial().pass);
    }

    private static boolean usesBlockContext(TerrainRenderPass pass) {
        var type = pass.vertexType();
        return type != ChunkMeshFormats.COMPACT && type != ChunkMeshFormats.VANILLA_LIKE
                && type != ChunkMeshFormats.QUAD_RELATIVE;
    }

    public boolean usesContextualMaterial() {
        return this.contextualMaterial;
    }

    /**
     * Replaces the slice this context renders from and returns the one it used before. The light
     * cache follows the new slice, so a context that outlives its build task can render a later
     * snapshot without reading the previous slice's blocks.
     *
     * <p>The deferred capture hands in {@link DeferredSlice} snapshots; this context renders chunk
     * builds, which need the concrete {@link WorldSlice} for {@code copyData} and the block-access
     * proxy, so it accepts the interface and keeps the concrete type internally.</p>
     */
    public DeferredSlice swapWorldSlice(DeferredSlice worldSlice) {
        WorldSlice previous = this.worldSlice;
        this.worldSlice = requireWorldSlice(worldSlice);
        this.lightDataCache.rebind(this.worldSlice);
        return previous;
    }

    private static WorldSlice requireWorldSlice(DeferredSlice slice) {
        if (slice instanceof WorldSlice worldSlice) {
            return worldSlice;
        }

        throw new IllegalArgumentException("VintageChunkBuildContext renders from WorldSlice snapshots, got "
                + slice.getClass().getName());
    }

    /**
     * Points this context at the scheduler-owned buffers of a deferred handoff. The context keeps
     * ownership of its own {@code buffers}; the handoff buffers are released by the task that
     * provided them.
     */
    public void setHandoffBuffers(@Nullable ChunkBuildBuffers buffers) {
        this.handoffBuffers = buffers;
    }

    /** Buffers the current render must write to: the handoff buffers when set, otherwise the context's own. */
    public ChunkBuildBuffers getRenderBuffers() {
        ChunkBuildBuffers buffers = this.handoffBuffers;
        return buffers != null ? buffers : this.buffers;
    }

    /**
     * The section pass mask the deferred scan fills in. Every bit is a block the build thread may not
     * mesh, so the render-thread capture has to draw it.
     */
    public long[] getDeferredMask() {
        return this.deferredMask;
    }

    /** Preserve the host's required cells across an optional client mask edit. */
    public long[] saveDeferredMask() {
        if (this.requiredDeferredMask == null) this.requiredDeferredMask = new long[this.deferredMask.length];
        System.arraycopy(this.deferredMask, 0, this.requiredDeferredMask, 0, this.deferredMask.length);
        return this.requiredDeferredMask;
    }

    public void setupTranslation(int x, int y, int z) {
        this.lightDataCache.reset(x, y, z);

        this.offX = x;
        this.offY = y;
        this.offZ = z;
    }

    public BufferBuilder getBufferForLayer(BlockRenderLayer layer) {
        var builder = this.worldRenderers[layer.ordinal()];
        if (builder == null) {
            builder = new ChunkBufferBuilder(this, layer);
            this.worldRenderers[layer.ordinal()] = builder;
        }
        if (!this.usedWorldRenderers[layer.ordinal()]) {
            builder.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            builder.setTranslation(-this.offX, -this.offY, -this.offZ);
            this.usedWorldRenderers[layer.ordinal()] = true;
        }
        return builder;
    }


    /** Returns the count for a vanilla buffer without creating one for an unused layer. */
    public int getExistingVertexCount(BlockRenderLayer layer) {
        return this.usedWorldRenderers[layer.ordinal()] ? this.worldRenderers[layer.ordinal()].getVertexCount() : 0;
    }

    public void convertVanillaDataToCeleritasData(ChunkBuildBuffers buffers) {
        var renderers = this.worldRenderers;
        var used = this.usedWorldRenderers;
        for (int i = 0; i < renderers.length; i++) {
            if(!used[i]) {
                continue;
            }
            var bufferBuilder = Objects.requireNonNull(renderers[i]);
            bufferBuilder.finishDrawing();
            used[i] = false;
            ByteBuffer rawBuffer = bufferBuilder.getByteBuffer();
            BufferBuilderExtension extension = bufferBuilder instanceof BufferBuilderExtension value ? value : null;
            BlockRenderLayer layer = LAYERS[i];
            List<VanillaQuadContext> quadContexts = extension != null
                    ? extension.actinium$consumeQuadContexts()
                    : Collections.emptyList();
            var material = buffers.getRenderPassConfiguration().getMaterialForRenderType(layer);
            copyBlockData(rawBuffer, buffers, material, layer, quadContexts);
        }
    }

    public void beginVanillaBlockRender(BufferBuilder buffer, BlockPos pos, IBlockState state,
                                        BlockRenderLayer layer) {
        this.beginVanillaBlockRender(buffer, pos, state, layer, null);
    }

    /** Preserves an explicit terrain material beside each quad written by Forge's lighter. */
    public void beginVanillaBlockRender(BufferBuilder buffer, BlockPos pos, IBlockState state,
                                        BlockRenderLayer layer, @Nullable Material material) {
        // Set before the extension check: the dispatcher hook reads this flag from the buffer even
        // when the buffer carries no quad-context extension.
        if (buffer instanceof ChunkBufferBuilder chunkBuffer) {
            chunkBuffer.setForceVanillaRendering(
                    SnowRealMagicCompat.shouldForceVanillaRender(state.getBlock())
                            || ArchitectureCraftCompat.shouldForceVanillaRender(state.getBlock()));
        }

        if (!(buffer instanceof BufferBuilderExtension extension)) {
            return;
        }

        IBlockState deferredState = null;
        int shaderBlockId = -1;
        short renderType = ExtendedDataHelper.BLOCK_RENDER_TYPE;
        if (this.writeStainedGlassDepth && layer == BlockRenderLayer.TRANSLUCENT
                && VintageTranslucentMaterials.isStainedGlass(state.getBlock())) {
            // Keep the source state until the quad's terrain material and shader ID are selected together.
            deferredState = state;
        } else {
            boolean waterloggedWater = FarmersFutureDelightCompat.usesWaterIdentity(state, layer);
            Block shaderBlock = waterloggedWater ? Blocks.WATER : state.getBlock();
            ShaderProvider provider = ShaderProviderHolder.getProvider();
            boolean hasMetadata = !waterloggedWater && requiresShaderMetadata(provider, shaderBlock);
            int rawMetadata = hasMetadata ? shaderBlock.getMetaFromState(state) : 0;
            int shaderMetadata = hasMetadata
                    ? BlockMaterialMapping.resolveShaderMetadata(state, pos, this.worldSlice, rawMetadata) : 0;
            shaderBlockId = resolveShaderBlockStateId(provider, shaderBlock, shaderMetadata);
            if (!waterloggedWater) {
                int nbtBlockId = resolveBlockNbtId(state, pos, rawMetadata, hasMetadata);
                if (nbtBlockId != -1) {
                    shaderBlockId = nbtBlockId;
                }
            }
            if (waterloggedWater || state.getMaterial() == WATER || state.getMaterial() == LAVA) {
                renderType = ExtendedDataHelper.FLUID_RENDER_TYPE;
            }
        }

        // Forge callbacks may depend on the render phase, and the caller can reuse its mutable position.
        int localX = pos.getX() & 15;
        int localY = pos.getY() & 15;
        int localZ = pos.getZ() & 15;
        byte lightValue = deferredState == null ? (byte) state.getLightValue(this.worldSlice, pos) : 0;
        boolean allowOptimization = !(buffer instanceof ChunkBufferBuilder chunkBuffer) || chunkBuffer.isAllowRenderPassOptimization();
        if (material == null && CutoutGlass.eligibleBlock(layer, state)
                && renderType != ExtendedDataHelper.FLUID_RENDER_TYPE) {
            material = this.renderPassConfiguration.namedMaterials().get(CutoutGlass.KEY);
        }
        extension.actinium$setPendingQuadContext(localX, localY, localZ, shaderBlockId, renderType, lightValue,
                deferredState, allowOptimization, material);
    }

    public void beginVanillaFluidRender(BufferBuilder buffer, BlockPos pos, IBlockState state) {
        if (buffer instanceof ChunkBufferBuilder chunkBuffer) {
            // A Fluidlogged fluid can be a MODEL state, so the dispatcher hook has to be told that
            // this render belongs to the vanilla path.
            chunkBuffer.setForceVanillaRendering(true);
        }

        if (!(buffer instanceof BufferBuilderExtension extension)) {
            return;
        }

        ShaderProvider provider = ShaderProviderHolder.getProvider();
        Block block = state.getBlock();
        int effectiveMetadata = requiresShaderMetadata(provider, block)
                ? BlockMaterialMapping.resolveShaderMetadata(state, pos, this.worldSlice, block.getMetaFromState(state)) : 0;
        extension.actinium$setActiveQuadContext(new VanillaQuadContext(
                pos.getX() & 15,
                pos.getY() & 15,
                pos.getZ() & 15,
                resolveShaderBlockStateId(provider, block, effectiveMetadata),
                ExtendedDataHelper.FLUID_RENDER_TYPE,
                (byte) state.getLightValue(this.worldSlice, pos)
        ));
    }

    public void endVanillaRender(BufferBuilder buffer) {
        if (buffer instanceof ChunkBufferBuilder chunkBuffer) {
            chunkBuffer.setForceVanillaRendering(false);
            chunkBuffer.setFastModelRender(false);
        }
        if (buffer instanceof BufferBuilderExtension extension) {
            extension.actinium$setActiveQuadContext(null);
        }
    }

    @Override
    public void cleanup() {
        super.cleanup();
        this.handoffBuffers = null;
        this.worldSlice.reset();
        this.discardVanillaBuffers();
    }

    /**
     * Drops the vertices a vanilla render appended to the per-layer buffers without encoding them.
     *
     * <p>The deferred capture reads the bytes of one block out of these buffers and hands them to a
     * build thread, so it has to start every capture from empty buffers. The immediate path instead
     * drains them through {@link #convertVanillaDataToCeleritasData(ChunkBuildBuffers)}.</p>
     */
    public void discardVanillaBuffers() {
        for (int i = 0; i < LAYERS.length; i++) {
            if (!this.usedWorldRenderers[i]) {
                continue;
            }

            BufferBuilder builder = Objects.requireNonNull(this.worldRenderers[i]);

            // A render that failed may already have ended the drawing itself; finishing it twice
            // would replace the failure that is on its way to the crash report.
            if (builder instanceof BufferBuilderExtension extension) {
                if (extension.actinium$isDrawing()) {
                    builder.finishDrawing();
                }
                extension.actinium$consumeQuadContexts();
            } else {
                builder.finishDrawing();
            }

            builder.reset();
            this.usedWorldRenderers[i] = false;
        }
    }

    @Override
    public void destroy() {
        // cleanup() returns the snapshot to the section cache and drops the vanilla render buffers;
        // skipping it here would leave the cloned sections referenced by a discarded context.
        cleanup();
        super.destroy();
    }

    private static final int BLOCK_VERTEX_FORMAT_SIZE;

    static {
        var format = DefaultVertexFormats.BLOCK;
        int size = 0;
        for (int i = 0; i < format.getElementCount(); i++) {
            size += format.getElement(i).getSize();
        }
        BLOCK_VERTEX_FORMAT_SIZE = size;
    }

    /**
     * Encodes vanilla-format vertices into the mesh buffers.
     *
     * <p>The immediate path calls this for the whole layer buffer once a section is meshed; the
     * finish step of a deferred mesh calls it once per captured block, with a view of exactly that
     * block's bytes.</p>
     *
     * @param source vertices in {@code DefaultVertexFormats.BLOCK} layout, read from its position to its limit
     * @param buffers mesh buffers the encoded quads are written to
     * @param material material of the source layer
     * @param layer vanilla render layer the vertices were produced for
     * @param quadContexts shader metadata of the quads, in quad order
     */
    public void copyBlockData(ByteBuffer source, ChunkBuildBuffers buffers, Material material, BlockRenderLayer layer, List<VanillaQuadContext> quadContexts) {
        int vsize = BLOCK_VERTEX_FORMAT_SIZE;
        int numQuads = source.remaining() / (vsize * 4);
        long ptr = LWJGL.memAddress(source);
        var quad = ChunkVertexEncoder.Vertex.uninitializedQuad();
        final var configuration = buffers.getRenderPassConfiguration();
        final var materialSelector = new VanillaQuadMaterial(material, configuration, this.useRenderPassOptimization);
        var animatedSpritesList = ((MinecraftBuiltRenderSectionData<TextureAtlasSprite, TileEntity>)buffers.getSectionContextBundle()).animatedSprites;
        BlockMaterialMapping.RawMetadata rawMetadata = null;

        for(int q = 0; q < numQuads; q++) {
            float uSum = 0, vSum = 0;
            for(int v = 0; v < 4; v++) {
                var vertex = quad[v];
                vertex.x = LWJGL.memGetFloat(ptr);
                vertex.y = LWJGL.memGetFloat(ptr + 4);
                vertex.z = LWJGL.memGetFloat(ptr + 8);
                vertex.color = LWJGL.memGetInt(ptr + 12);
                vertex.u = LWJGL.memGetFloat(ptr + 16);
                vertex.v = LWJGL.memGetFloat(ptr + 20);
                uSum += vertex.u;
                vSum += vertex.v;
                vertex.light = LWJGL.memGetInt(ptr + 24);
                ptr += vsize;
            }
            TextureAtlasSprite sprite = this.textureAtlas.celeritas$findFromUV(uSum * 0.25f, vSum * 0.25f);
            if (sprite != null && sprite.hasAnimationMetadata()) {
                animatedSpritesList.add(sprite);
            }
            int trueNormal = QuadUtil.calculateNormal(quad);
            for (int v = 0; v < 4; v++) {
                var vertex = quad[v];
                vertex.vanillaNormal = trueNormal;
                vertex.trueNormal = trueNormal;
            }
            ModelQuadFacing facing = QuadUtil.findNormalFace(trueNormal);
            VanillaQuadContext quadContext = q < quadContexts.size() ? quadContexts.get(q) : null;
            IBlockState sourceState = quadContext == null ? null : quadContext.deferredBlockState();
            if (sourceState != null) {
                if (rawMetadata == null) rawMetadata = new BlockMaterialMapping.RawMetadata();
                quadContext = resolveDeferredBlockContext(quadContext, rawMetadata);
            }
            boolean isFluidQuad = quadContext != null && quadContext.renderType() == ExtendedDataHelper.FLUID_RENDER_TYPE;
            Material translucentMaterial = VintageTranslucentMaterials.select(configuration, layer, material,
                    sourceState == null ? null : sourceState.getBlock(), isFluidQuad, this.writeStainedGlassDepth);
            Material override = quadContext == null ? null : quadContext.renderMaterial();
            boolean glass = override != null && override == configuration.namedMaterials().get(CutoutGlass.KEY);
            Material correctMaterial = override != null && !glass ? override
                    : isFluidQuad || translucentMaterial != material ? translucentMaterial
                    : materialSelector.choose(quadContext, facing, sprite, quad);
            if (glass || (override == null && sourceState != null && !isFluidQuad
                    && CutoutGlass.eligibleBlock(layer, sourceState))) {
                correctMaterial = CutoutGlass.select(configuration, correctMaterial, sprite);
            }

            ChunkModelBuilder builder = buffers.get(correctMaterial);
            ContextAwareChunkVertexEncoder encoder = this.prepareVanillaEncoder(builder, quadContext);
            if (RenderCaptures.wants(CaptureEvidence.RESOURCES)) {
                VanillaQuadContext captured = quadContext;
                TerrainCapture.quad("vanilla_buffer", correctMaterial, quad, () -> captured == null
                    ? Map.of("layer", layer.name(), "blockIdentityAvailable", false)
                    : Map.of("layer", layer.name(), "blockIdentityAvailable", true,
                        "blockPosition", new int[]{captured.localPosX(), captured.localPosY(), captured.localPosZ()},
                        "blockStateId", captured.blockStateId(), "renderType", (int) captured.renderType(),
                        "lightValue", (int) captured.lightValue()));
            }
            builder.getVertexBuffer(facing).push(quad, correctMaterial);
            if (encoder != null) {
                encoder.finishRenderingBlock();
            }
        }
    }

    private VanillaQuadContext resolveDeferredBlockContext(VanillaQuadContext context, BlockMaterialMapping.RawMetadata rawMetadata) {
        IBlockState deferredState = context.deferredBlockState();
        BlockPos pos = new BlockPos(
                this.offX + context.localPosX(),
                this.offY + context.localPosY(),
                this.offZ + context.localPosZ()
        );
        Block block = deferredState.getBlock();
        ShaderProvider provider = ShaderProviderHolder.getProvider();
        int shaderMetadata = requiresShaderMetadata(provider, block)
                ? BlockMaterialMapping.resolveShaderMetadata(deferredState, pos, this.worldSlice, rawMetadata.get(deferredState)) : 0;
        int shaderBlockId = resolveShaderBlockStateId(provider, block, shaderMetadata);
        byte lightValue = (byte) deferredState.getLightValue(this.worldSlice, pos);
        return context.withResolvedBlockState(shaderBlockId, lightValue);
    }

    private ContextAwareChunkVertexEncoder prepareVanillaEncoder(ChunkModelBuilder builder, VanillaQuadContext quadContext) {
        if (!(builder.getEncoder() instanceof ContextAwareChunkVertexEncoder encoder) || quadContext == null) {
            return null;
        }

        this.vanillaBlockRenderContext.set(
                quadContext.localPosX(),
                quadContext.localPosY(),
                quadContext.localPosZ(),
                quadContext.blockStateId(),
                quadContext.renderType(),
                quadContext.lightValue()
        );
        RenderDebugHooksHolder.logTerrainMaterialSample(
                "vanilla-fallback",
                quadContext.blockStateId(),
                quadContext.renderType(),
                quadContext.lightValue(),
                quadContext.localPosX(),
                quadContext.localPosY(),
                quadContext.localPosZ(),
                0.0f,
                0.0f
        );
        encoder.prepareToRenderVanilla(this.vanillaBlockRenderContext);
        return encoder;
    }

    private static boolean requiresShaderMetadata(@Nullable ShaderProvider provider, Block block) {
        return provider != null && provider.requiresBlockMetadata(block);
    }

    private static int resolveShaderBlockStateId(@Nullable ShaderProvider provider, Block block, int metadata) {
        return provider != null ? provider.getBlockStateId(block, metadata) : Block.getIdFromBlock(block);
    }

    private int resolveBlockNbtId(IBlockState state, BlockPos pos, int rawMetadata, boolean hasMetadata) {
        var nbtMap = BlockRenderingSettings.INSTANCE.getBlockNbtMap();
        Block block = state.getBlock();
        if (nbtMap == null || !nbtMap.hasConditions(block) || !block.hasTileEntity(state)) {
            return -1;
        }

        TileEntity tileEntity = this.worldSlice.getTileEntity(pos);
        if (tileEntity == null) {
            return -1;
        }
        int metadata = hasMetadata && BlockMaterialMapping.isStandardState(state) ? rawMetadata : block.getMetaFromState(state);
        return BlockRenderingSettings.INSTANCE.resolveBlockNbtId(block, metadata, tileEntity);
    }
}
