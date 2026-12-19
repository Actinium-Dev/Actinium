package com.gtnewhorizons.angelica.api.terrain;

import com.dhj.actinium.compat.architecturecraft.ArchitectureCraftCompat;
import com.dhj.actinium.compat.ctm.CtmLayerCompat;
import com.dhj.actinium.compat.farmersfuturedelight.FarmersFutureDelightCompat;
import com.dhj.actinium.compat.snowrealmagic.SnowRealMagicCompat;
import com.dhj.actinium.render.terrain.InvalidFluidRenderState;
import com.dhj.actinium.resourcepack.color.ResourcePackColors;
import com.dhj.actinium.texture.TextureMapExtension;
import com.gtnewhorizons.angelica.api.terrain.TerrainLighter.BakedBlock;
import dhj.embeddedt.embeddium.api.util.ColorABGR;
import dhj.embeddedt.embeddium.api.util.ColorARGB;
import dhj.embeddedt.embeddium.impl.model.quad.BakedQuadView;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkColorWriter;
import dhj.embeddedt.embeddium.impl.util.ModelQuadUtil;
import net.coderbot.iris.celeritas.buffer.ShaderMaterialOverrideState;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

/** Reuses a private buffer so baking cannot disturb a caller's open tessellator. */
final class TerrainBaker {
    private static final BakedBlock EMPTY = new BakedBlock(new int[0], new int[0], false);
    private final BufferBuilder buffer = new BufferBuilder(1024);
    private final float[] brightness = new float[4];
    private final int[] light = new int[4];

    BakedBlock bake(TerrainLighter lighter, IBlockAccess world, IBlockState state, BlockPos pos, BlockRenderLayer layer) {
        if (InvalidFluidRenderState.shouldSkip(state, world, pos)) return EMPTY;
        var block = state.getBlock();
        BlockRenderLayer override = TerrainRendering.getRenderLayerOverride(block);
        if (override != null && layer != override) return EMPTY;

        BlockRenderLayer previousLayer = MinecraftForgeClient.getRenderLayer();
        int previousId = ShaderMaterialOverrideState.getBlockId();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        try {
            ForgeHooksClient.setRenderLayer(layer);
            if (!block.canRenderInLayer(state, layer) && override == null
                    && !FarmersFutureDelightCompat.shouldForceTranslucentLayer(state, layer)) return EMPTY;
            TerrainRendering.setMeshing(buffer, true);
            IBlockState material = state;
            boolean model = state.getRenderType() == EnumBlockRenderType.MODEL;
            boolean sourceLayers = override != null && model && CtmLayerCompat.requiresSourceLayers(state, world, pos, layer);
            boolean fast = model && !sourceLayers && TerrainRendering.usesTerrainLighting()
                    && !SnowRealMagicCompat.shouldForceVanillaRender(block)
                    && !ArchitectureCraftCompat.shouldForceVanillaRender(block);
            if (fast) {
                material = bakeModel(lighter, world, state, pos, layer);
            } else {
                // The dispatcher emits world positions and already computes colors and light.
                buffer.setTranslation(-pos.getX(), -pos.getY(), -pos.getZ());
                var dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
                if (sourceLayers) {
                    CtmLayerCompat.renderSourceLayers(state, () -> dispatcher.renderBlock(state, pos, world, buffer));
                } else {
                    dispatcher.renderBlock(state, pos, world, buffer);
                }
                if (FarmersFutureDelightCompat.usesWaterIdentity(state, layer)) material = Blocks.WATER.getDefaultState();
            }
            if (buffer.getVertexCount() == 0) return EMPTY;
            if ((buffer.getVertexCount() & 3) != 0) throw new IllegalStateException("Incomplete terrain quad");
            if (!fast) captureAtlasSprites();
            int blockId = TerrainRendering.getBlockMaterialId(world, material, pos);
            int[] ids = TerrainRendering.getQuadMaterialIds(buffer, blockId);
            int[] data = new int[buffer.getVertexCount() * DefaultVertexFormats.BLOCK.getIntegerSize()];
            buffer.getByteBuffer().position(0).asIntBuffer().get(data);
            return new BakedBlock(data, ids, TerrainRendering.isFluid(material));
        } finally {
            ShaderMaterialOverrideState.setBlockId(previousId);
            ForgeHooksClient.setRenderLayer(previousLayer);
            TerrainRendering.setMeshing(buffer, false);
            buffer.setTranslation(0, 0, 0);
            buffer.finishDrawing();
        }
    }

    private IBlockState bakeModel(TerrainLighter lighter, IBlockAccess world, IBlockState state, BlockPos pos,
                                  BlockRenderLayer layer) {
        if (world.getWorldType() != WorldType.DEBUG_ALL_BLOCK_STATES) state = state.getActualState(world, pos);
        var model = Minecraft.getMinecraft().getBlockRendererDispatcher().getModelForState(state);
        state = state.getBlock().getExtendedState(state, world, pos);
        boolean smooth = TerrainRendering.isSmoothLit(world, pos, state, model);
        ChunkColorWriter colors = TerrainRendering.usesSeparateAo() ? ChunkColorWriter.SEPARATE_AO : ChunkColorWriter.EMBEDDIUM;
        Vec3d offset = state.getOffset(world, pos);
        long seed = MathHelper.getPositionRandom(pos);
        for (EnumFacing side : EnumFacing.VALUES) {
            var faces = model.getQuads(state, side, seed);
            if (faces.isEmpty() || !state.shouldSideBeRendered(world, pos, side)) continue;
            for (BakedQuad face : faces) write(lighter, world, state, pos, offset, face, side, smooth, colors);
        }
        for (BakedQuad face : model.getQuads(state, null, seed)) {
            write(lighter, world, state, pos, offset, face, null, smooth, colors);
        }
        return FarmersFutureDelightCompat.usesWaterIdentity(state, model, layer) ? Blocks.WATER.getDefaultState() : state;
    }

    private void write(TerrainLighter lighter, IBlockAccess world, IBlockState state, BlockPos pos, Vec3d offset,
                       BakedQuad face, EnumFacing side, boolean smooth, ChunkColorWriter colors) {
        BakedQuadView view = BakedQuadView.of(face);
        lighter.light(face, pos, side, smooth, brightness, light);
        int tint = ResourcePackColors.block(state, world, pos, face.getTintIndex());
        if (tint == -1 && face.hasTintIndex()) {
            tint = Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world, pos, face.getTintIndex());
        }
        tint = ColorARGB.toABGR(tint) | 0xff000000;
        for (int i = 0; i < 4; i++) {
            int color = colors.writeColor(ModelQuadUtil.mixARGBColors(tint, view.getColor(i)), brightness[i]);
            buffer.pos(view.getX(i) + offset.x, view.getY(i) + offset.y, view.getZ(i) + offset.z)
                    .color(ColorABGR.unpackRed(color), ColorABGR.unpackGreen(color),
                            ColorABGR.unpackBlue(color), ColorABGR.unpackAlpha(color))
                    .tex(view.getTexU(i), view.getTexV(i))
                    .lightmap(light[i] >>> 16, light[i] & 0xffff).endVertex();
        }
    }

    private void captureAtlasSprites() {
        var atlas = (TextureMapExtension) Minecraft.getMinecraft().getTextureMapBlocks();
        ByteBuffer data = buffer.getByteBuffer();
        int stride = DefaultVertexFormats.BLOCK.getSize();
        int uv = DefaultVertexFormats.BLOCK.getUvOffsetById(0);
        for (int first = 0; first < buffer.getVertexCount(); first += 4) {
            float u = 0, v = 0;
            for (int i = 0; i < 4; i++) {
                int index = (first + i) * stride + uv;
                u += data.getFloat(index);
                v += data.getFloat(index + Float.BYTES);
            }
            var sprite = atlas.celeritas$findFromUV(u * 0.25f, v * 0.25f);
            if (sprite != null) TerrainRendering.recordSprite(sprite);
        }
    }
}
