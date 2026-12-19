package com.gtnewhorizons.angelica.api.terrain;

import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.terrain.sprite.SpriteUtil;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.api.shaders.ShaderPacks;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.buffer.ShaderMaterialOverrideState;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockStaticLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Client render-thread access to the terrain pipeline for structures outside chunk meshes.
 * Pair each begin with its end in a finally block. The caller owns the atlas, matrices,
 * lightmap, viewport, blend and depth state. Rebuild cached meshes when the reload count changes.
 */
public final class TerrainRendering {
    private static int drawDepth;
    private static boolean pushedPhase;
    private static int attributeDepth;
    private static SpriteCapture capture;

    private TerrainRendering() {}

    /** Selects the terrain program for a Forge pass. The outermost draw selects the program. */
    public static void beginTerrainDraw(boolean translucent) {
        beginTerrainDraw(translucent ? BlockRenderLayer.TRANSLUCENT : BlockRenderLayer.CUTOUT);
    }

    /** Selects the exact 1.12 terrain layer inside an active world render. */
    public static void beginTerrainDraw(BlockRenderLayer layer) {
        requireRenderThread();
        if (drawDepth == 0 && ShaderPacks.isInUse()) {
            WorldRenderingPhase phase = switch (layer) {
                case SOLID -> WorldRenderingPhase.TERRAIN_SOLID;
                case CUTOUT -> WorldRenderingPhase.TERRAIN_CUTOUT;
                case CUTOUT_MIPPED -> WorldRenderingPhase.TERRAIN_CUTOUT_MIPPED;
                case TRANSLUCENT -> WorldRenderingPhase.TERRAIN_TRANSLUCENT;
            };
            GbufferPrograms.pushOverridePhase(phase);
            pushedPhase = true;
        }
        drawDepth++;
    }

    /** Restores the enclosing program on the last matching end. */
    public static void endTerrainDraw() {
        requireRenderThread();
        if (drawDepth == 0) throw new IllegalStateException("endTerrainDraw without beginTerrainDraw");
        if (--drawDepth == 0 && pushedPhase) {
            pushedPhase = false;
            GbufferPrograms.popOverridePhase();
        }
    }

    /** Counts successful renderer installations, including world changes and resource reloads. */
    public static int getTerrainReloadCount() {
        requireRenderThread();
        return ActiniumWorldRenderer.getTerrainReloadCount();
    }

    /** True when ambient occlusion belongs in vertex alpha. */
    public static boolean usesSeparateAo() {
        requireRenderThread();
        return ShaderPacks.isInUse() && BlockRenderingSettings.INSTANCE.shouldUseSeparateAo();
    }

    /** True when the pack supplies the directional component of lighting. */
    public static boolean disablesDirectionalShading() {
        requireRenderThread();
        return ShaderPacks.isInUse() && BlockRenderingSettings.INSTANCE.shouldDisableDirectionalShading();
    }

    /** Whether the chunk renderer uses Actinium's light pipelines for ordinary models. */
    public static boolean usesTerrainLighting() {
        requireRenderThread();
        return ActiniumRuntime.options().performance.useFastBlockRenderer;
    }

    /** Matches the fast block renderer's AO selection, including model opt-out and emitted light. */
    public static boolean isSmoothLit(IBlockAccess world, BlockPos pos, IBlockState state, IBakedModel model) {
        requireRenderThread();
        return Minecraft.isAmbientOcclusionEnabled() && state.getLightValue(world, pos) == 0
                && model.isAmbientOcclusion(state);
    }

    /** Alpha cutoff of the standard terrain material for this layer without a pack. */
    public static float getAlphaCutoff(BlockRenderLayer layer) {
        return switch (layer) {
            case CUTOUT, CUTOUT_MIPPED -> AlphaCutoffParameter.HALF.cutoff();
            case SOLID, TRANSLUCENT -> AlphaCutoffParameter.ZERO.cutoff();
        };
    }

    /** The exclusive layer requested by block.properties, or null for normal Forge layer selection. */
    public static @Nullable BlockRenderLayer getRenderLayerOverride(Block block) {
        requireRenderThread();
        if (!ShaderPacks.isInUse()) return null;
        var overrides = BlockRenderingSettings.INSTANCE.getBlockTypeIds();
        var layer = overrides == null ? null : overrides.get(block);
        return layer == null ? null : layer.toVanillaLayer();
    }

    /** Forge pass of the pack override, or -1 when the block chooses its layers. */
    public static int getRenderPassOverride(Block block) {
        BlockRenderLayer layer = getRenderLayerOverride(block);
        if (layer == null) return -1;
        return layer == BlockRenderLayer.TRANSLUCENT ? 1 : 0;
    }

    /** Raw block.properties lookup. Unmapped blocks and the built-in renderer use -1. */
    public static int getBlockMaterialId(Block block, int metadata) {
        requireRenderThread();
        return ShaderPacks.isInUse() ? BlockRenderingSettings.INSTANCE.getBlockStateId(block, metadata) : -1;
    }

    /** Resolves position-dependent metadata, fluid counterparts and structure-local tile entity NBT. */
    public static int getBlockMaterialId(IBlockAccess world, IBlockState state, BlockPos pos) {
        requireRenderThread();
        if (!ShaderPacks.isInUse()) return -1;
        Block block = state.getBlock();
        int metadata = block.getMetaFromState(state);
        var settings = BlockRenderingSettings.INSTANCE;
        var conditions = settings.getBlockNbtMap();
        if (conditions != null && conditions.hasConditions(block) && block.hasTileEntity(state)) {
            var tile = world.getTileEntity(pos);
            if (tile != null) {
                // Structure block accesses can reuse a tile at the same position without advancing world time.
                int id = conditions.resolve(block, tile.writeToNBT(new NBTTagCompound()), metadata);
                if (id != -1) return id;
            }
        }
        int effective = BlockMaterialMapping.resolveShaderMetadata(state, pos, world, metadata);
        int id = settings.getBlockStateId(block, effective);
        if (id != -1 || !isFluid(state)) return id;
        if (block instanceof BlockStaticLiquid) {
            return settings.getBlockStateId(BlockLiquid.getFlowingBlock(state.getMaterial()), effective);
        }
        if (block instanceof BlockDynamicLiquid) {
            return settings.getBlockStateId(BlockLiquid.getStaticBlock(state.getMaterial()), effective);
        }
        return -1;
    }

    /** Identifies the water and lava materials encoded with fluid render type 1. */
    public static boolean isFluid(IBlockState state) {
        return state.getMaterial() == Material.WATER || state.getMaterial() == Material.LAVA;
    }

    /** Resolves the current per-vertex Iris material override during emission. */
    public static int getMaterialId(int blockMaterialId) {
        requireRenderThread();
        int override = ShaderMaterialOverrideState.getBlockId();
        return override >= 0 ? override : blockMaterialId;
    }

    /**
     * Starts recording material overrides on an empty, dedicated GL_QUADS buffer after begin.
     * Stop recording in finally. The records remain readable until the next begin.
     */
    public static void setMeshing(BufferBuilder buffer, boolean meshing) {
        requireRenderThread();
        var extension = (BufferBuilderExtension) buffer;
        if (meshing && (!extension.actinium$isDrawing() || buffer.getDrawMode() != GL11.GL_QUADS
                || buffer.getVertexCount() != 0)) {
            throw new IllegalArgumentException("Material recording requires a fresh GL_QUADS buffer");
        }
        extension.actinium$setActiveQuadContext(meshing ? new VanillaQuadContext(0, 0, 0, -1, (short) 0, (byte) 0) : null);
    }

    /** Takes one snapshot of recorded overrides before the buffer is reused. */
    public static int[] getQuadMaterialIds(BufferBuilder buffer, int blockMaterialId) {
        requireRenderThread();
        var records = ((BufferBuilderExtension) buffer).actinium$copyQuadContexts();
        if (records.size() * 4 != buffer.getVertexCount()) {
            throw new IllegalStateException("Expected one recorded material per complete terrain quad");
        }
        int[] ids = new int[records.size()];
        for (int quad = 0; quad < ids.length; quad++) {
            int override = records.get(quad).blockStateId();
            ids[quad] = override >= 0 ? override : blockMaterialId;
        }
        return ids;
    }

    /** Attribute index for mc_Entity (material ID and fluid flag as two shorts). */
    public static int getMaterialAttributeLocation() {
        return ProgramCreator.MC_ENTITY;
    }

    /** Attribute index for mc_midTexCoord (two floats). */
    public static int getMidTexCoordAttributeLocation() {
        return ProgramCreator.MC_MID_TEX_COORD;
    }

    /** Attribute index for at_tangent (xyz and handedness). */
    public static int getTangentAttributeLocation() {
        return ProgramCreator.AT_TANGENT;
    }

    /** Attribute index for at_midBlock (offset to block center and emitted light). */
    public static int getMidBlockAttributeLocation() {
        return ProgramCreator.AT_MIDBLOCK;
    }

    /** Suppresses FFP attribute generation for caller-supplied vertex arrays. */
    public static void beginOwnExtendedAttributes() {
        requireRenderThread();
        FfpExtendedAttribs.beginInternalDraw();
        attributeDepth++;
    }

    /** Restores automatic attribute generation after the last matching end. */
    public static void endOwnExtendedAttributes() {
        requireRenderThread();
        if (attributeDepth == 0) throw new IllegalStateException("Unmatched endOwnExtendedAttributes");
        FfpExtendedAttribs.endInternalDraw();
        attributeDepth--;
    }

    /** Starts a nested recording for animated sprites used during baking. */
    public static SpriteCapture captureSprites() {
        requireRenderThread();
        return capture = new SpriteCapture(capture);
    }

    /** Records a pre-baked sprite whose UVs may have been read before capture started. */
    public static void recordSprite(TextureAtlasSprite sprite) {
        if (ClientRenderThread.isCurrent() && capture != null && sprite.hasAnimationMetadata()) {
            capture.sprites.add(sprite);
        }
    }

    /** Stores distinct animated sprites for a reusable mesh. Close inside the bake's try-with-resources. */
    public static final class SpriteCapture implements AutoCloseable {
        private final Set<TextureAtlasSprite> sprites = Collections.newSetFromMap(new IdentityHashMap<>());
        private SpriteCapture parent;
        private boolean closed;

        private SpriteCapture(SpriteCapture parent) {
            this.parent = parent;
        }

        /** Marks a finished capture visible for this frame. */
        public void markUsed() {
            requireRenderThread();
            if (!closed) throw new IllegalStateException("Close the sprite capture before drawing");
            sprites.forEach(SpriteUtil::markSpriteActive);
        }

        @Override
        public void close() {
            requireRenderThread();
            if (closed) return;
            if (capture != this) throw new IllegalStateException("Close sprite captures in reverse order");
            if (parent != null) parent.sprites.addAll(sprites);
            capture = parent;
            parent = null;
            closed = true;
        }
    }

    static void requireRenderThread() {
        if (!ClientRenderThread.isCurrent()) throw new IllegalStateException("Terrain rendering requires the render thread");
    }
}
