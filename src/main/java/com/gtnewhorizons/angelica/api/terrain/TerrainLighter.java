package com.gtnewhorizons.angelica.api.terrain;

import com.dhj.actinium.render.terrain.compile.light.LightDataCache;
import com.dhj.actinium.render.terrain.compile.light.VintageDiffuseProvider;
import dhj.embeddedt.embeddium.api.util.NormI8;
import dhj.embeddedt.embeddium.impl.model.light.LightMode;
import dhj.embeddedt.embeddium.impl.model.light.LightPipelineProvider;
import dhj.embeddedt.embeddium.impl.model.light.data.QuadLightData;
import dhj.embeddedt.embeddium.impl.model.quad.BakedQuadView;
import dhj.embeddedt.embeddium.impl.model.quad.ModelQuad;
import dhj.embeddedt.embeddium.impl.model.quad.ModelQuadView;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFlags;
import dhj.embeddedt.embeddium.impl.util.ModelQuadUtil;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import java.util.Arrays;
import java.util.Objects;

/**
 * Reusable render-thread lighter for structure meshes. Use try (var bake = lighter.reset(access))
 * to release all references to the block access on success or failure.
 */
public final class TerrainLighter implements AutoCloseable {
    private final Region[] regions = new Region[16];
    private final ModelQuad quad = new ModelQuad();
    private final QuadLightData output = new QuadLightData();
    private final float[] fluidCorners = new float[12];
    private ModelQuadFacing fluidFace;
    private BlockPos fluidPos;
    private Region last;
    private long clock;
    private IBlockAccess world;
    private TerrainBaker baker;

    /** Starts a new bake. A lighter may be reused after release, including with the same access. */
    public TerrainLighter reset(IBlockAccess access) {
        TerrainRendering.requireRenderThread();
        Objects.requireNonNull(access, "access");
        if (world != null) release();
        world = access;
        return this;
    }

    /** Invalidates all section caches and detaches the world. */
    public void release() {
        TerrainRendering.requireRenderThread();
        world = null;
        last = null;
        fluidFace = null;
        fluidPos = null;
        for (Region region : regions) {
            if (region != null && region.used != 0) {
                region.cache.rebind(null);
                region.used = 0;
            }
        }
    }

    @Override
    public void close() {
        release();
    }

    /** Bakes one layer of a block into independent block-local BLOCK vertices with per-quad material IDs. */
    public BakedBlock bakeBlock(IBlockState state, BlockPos pos, BlockRenderLayer layer) {
        checkActive();
        if (baker == null) baker = new TerrainBaker();
        return baker.bake(this, world, state, pos, layer);
    }

    /** Packed DefaultVertexFormats.BLOCK data and one material ID per consecutive group of four vertices. */
    public record BakedBlock(int[] vertices, int[] materialIds, boolean fluid) {
        /** Reads the material for a quad by its first vertex, before any sorting. */
        public int getQuadMaterialId(int firstVertex) {
            if ((firstVertex & 3) != 0) throw new IllegalArgumentException("Expected the start of a quad");
            return materialIds[firstVertex / 4];
        }
    }

    /**
     * Lights four xyz triples relative to the block origin. Outputs four AO/shade factors and
     * four packed lightmap coordinates (sky in the high word). Submit fluid faces in emission order.
     */
    public void light(float[] xyz, int x, int y, int z, boolean shade, boolean fluid, float[] brightness, int[] light) {
        checkActive();
        BlockPos pos = new BlockPos(x, y, z);
        light(world.getBlockState(pos), xyz, pos, shade, fluid, brightness, light);
    }

    /** Allows a block such as a stored fluid to differ from the host at pos. */
    public void light(IBlockState state, float[] xyz, BlockPos pos, boolean shade, boolean fluid,
                      float[] brightness, int[] light) {
        checkActive();
        boolean smooth = Minecraft.isAmbientOcclusionEnabled() && state.getLightValue(world, pos) == 0;
        light(xyz, pos, smooth, shade && !TerrainRendering.disablesDirectionalShading(), fluid, brightness, light);
    }

    /** Lights custom geometry with explicit AO eligibility and directional shading already selected by the caller. */
    public void light(float[] xyz, BlockPos pos, boolean smooth, boolean shade, boolean fluid,
                      float[] brightness, int[] light) {
        checkActive();
        if (xyz.length < 12 || brightness.length < 4 || light.length < 4 || xyz == brightness) {
            throw new IllegalArgumentException("Expected 12 coordinates and two independent four-vertex outputs");
        }
        for (int i = 0; i < 4; i++) {
            quad.setX(i, xyz[3 * i]);
            quad.setY(i, xyz[3 * i + 1]);
            quad.setZ(i, xyz[3 * i + 2]);
        }
        boolean reversed = fluid && fluidFace != null && pos.equals(fluidPos) && reversedFluid(xyz);
        ModelQuadFacing face = reversed ? fluidFace : nearestFace(quad.getComputedFaceNormal());
        quad.setLightFace(face);
        quad.setFlags(ModelQuadFlags.getQuadFlags(quad, face, fluid ? ModelQuadFlags.IS_VANILLA_SHADED : 0));
        calculate(quad, pos, ModelQuadFacing.UNASSIGNED, smooth, shade);
        if (fluid) {
            Arrays.fill(brightness, 0, 4, VintageDiffuseProvider.INSTANCE.getDiffuse(face, shade));
        } else {
            System.arraycopy(output.br, 0, brightness, 0, 4);
        }
        System.arraycopy(output.lm, 0, light, 0, 4);
        if (fluid && !reversed) {
            fluidPos = pos.toImmutable();
            fluidFace = face;
            System.arraycopy(xyz, 0, fluidCorners, 0, 12);
        } else {
            fluidFace = null;
        }
    }

    /** Uses Forge's baked light face, cull face, diffuse flag and minimum light per vertex. */
    public void light(BakedQuad baked, BlockPos pos, EnumFacing cullFace, boolean smooth,
                      float[] brightness, int[] light) {
        checkActive();
        if (brightness.length < 4 || light.length < 4) throw new IllegalArgumentException("Expected four vertices");
        fluidFace = null;
        BakedQuadView view = BakedQuadView.of(baked);
        boolean shade = view.hasShade() && !TerrainRendering.disablesDirectionalShading();
        calculate(view, pos, VintageDiffuseProvider.fromEnumFacingOrUnassigned(cullFace), smooth, shade);
        for (int i = 0; i < 4; i++) {
            brightness[i] = output.br[i];
            light[i] = ModelQuadUtil.mergeBakedLight(view.getLight(i), view.getVanillaLightEmission(), output.lm[i]);
        }
        if (baked.getSprite() != null) TerrainRendering.recordSprite(baked.getSprite());
    }

    private void calculate(ModelQuadView view, BlockPos pos, ModelQuadFacing cull, boolean smooth, boolean shade) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        Region region = regionFor(x & ~15, y & ~15, z & ~15);
        region.lighters.getLighter(smooth ? LightMode.SMOOTH : LightMode.FLAT)
                .calculate(view, x, y, z, output, cull, view.getLightFace(), shade, true);
    }

    private static ModelQuadFacing nearestFace(int normal) {
        EnumFacing face = EnumFacing.getFacingFromVector(
                NormI8.unpackX(normal), NormI8.unpackY(normal), NormI8.unpackZ(normal));
        return VintageDiffuseProvider.fromEnumFacing(face);
    }

    private boolean reversedFluid(float[] xyz) {
        // Vanilla reverses the top around vertex 0 and the sides around the last vertex.
        return reversedFluid(xyz, 0) || reversedFluid(xyz, 3);
    }

    private boolean reversedFluid(float[] xyz, int first) {
        for (int i = 0; i < 4; i++) {
            int source = ((first - i) & 3) * 3;
            if (xyz[3 * i] != fluidCorners[source] || xyz[3 * i + 1] != fluidCorners[source + 1]
                    || xyz[3 * i + 2] != fluidCorners[source + 2]) return false;
        }
        return true;
    }

    private void checkActive() {
        TerrainRendering.requireRenderThread();
        if (world == null) throw new IllegalStateException("Call reset before baking terrain");
    }

    private Region regionFor(int x, int y, int z) {
        if (last != null && last.matches(x, y, z)) return last;
        Region oldest = regions[0];
        for (int i = 0; i < regions.length; i++) {
            Region region = regions[i];
            if (region == null || region.used == 0) {
                if (region == null) regions[i] = region = new Region();
                region.cache.rebind(world);
                oldest = region;
                break;
            }
            if (region.matches(x, y, z)) {
                region.used = ++clock;
                return last = region;
            }
            if (region.used < oldest.used) oldest = region;
        }
        oldest.x = x;
        oldest.y = y;
        oldest.z = z;
        oldest.used = ++clock;
        oldest.cache.reset(x, y, z);
        oldest.lighters.reset();
        return last = oldest;
    }

    private static final class Region {
        final LightDataCache cache = new LightDataCache(null);
        final LightPipelineProvider lighters = new LightPipelineProvider(cache, VintageDiffuseProvider.INSTANCE, false);
        int x, y, z;
        long used;

        boolean matches(int x, int y, int z) {
            return this.x == x && this.y == y && this.z == z;
        }
    }
}
