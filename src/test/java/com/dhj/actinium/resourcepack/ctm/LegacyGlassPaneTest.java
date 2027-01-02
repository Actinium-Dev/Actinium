package com.dhj.actinium.resourcepack.ctm;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import com.dhj.actinium.resourcepack.ctm.api.client.QuadProcessor;
import com.dhj.actinium.resourcepack.ctm.client.processor.ProcessingDataKeys;
import com.dhj.actinium.resourcepack.ctm.client.processor.simple.CompactQuadProcessor;
import com.dhj.actinium.resourcepack.ctm.client.properties.OrientedConnectingCtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.util.QuadUtil;
import com.dhj.actinium.resourcepack.ctm.impl.client.ProcessingContextImpl;
import net.minecraft.block.BlockStainedGlassPane;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyGlassPaneTest {
    private static final TextureAtlasSprite GLASS = new Sprite("minecraft:blocks/glass");
    private static final TextureAtlasSprite RIM = new Sprite("minecraft:blocks/glass_pane_top");

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void stainedCornerUsesDifferentTileSegmentsOnTheInsideAndOutside() {
        var model = new LegacyGlassPane.Model(new LegacyGlassPane.Connections(true, false, true, false),
                true, DefaultVertexFormats.BLOCK, GLASS, RIM);
        var walls = new ArrayList<BakedQuad>();
        model.addWall(walls, EnumFacing.NORTH);
        model.addWall(walls, EnumFacing.SOUTH);
        var inside = walls.getFirst();
        var outside = walls.getLast();
        assertEquals(7f / 16, rightmostX(inside));
        assertEquals(9f / 16, rightmostX(outside));
        assertEquals(0, QuadUtil.getU(inside, 0));
        assertEquals(7f / 16, QuadUtil.getU(outside, 0));
        assertEquals(0, QuadUtil.getV(inside, 0));
        assertEquals(1, QuadUtil.getV(inside, 1));
        assertEquals(0, inside.getTintIndex());
        assertFalse(inside.shouldApplyDiffuseLighting());
    }

    @Test
    void loneStainedPaneHasFourTipFacesButClearPaneHasOnlyTheCross() {
        var isolated = new LegacyGlassPane.Connections(false, false, false, false);
        var thick = new LegacyGlassPane.Model(isolated, true, DefaultVertexFormats.BLOCK, GLASS, RIM);
        var thin = new LegacyGlassPane.Model(isolated, false, DefaultVertexFormats.BLOCK, GLASS, RIM);
        var walls = new ArrayList<BakedQuad>();
        thick.addWall(walls, EnumFacing.NORTH);
        assertEquals(2, walls.size());
        var tip = walls.getLast();
        assertEquals(0, QuadUtil.positionComponent(tip, 0, 2));
        assertEquals(7f / 16, QuadUtil.getU(tip, 0));
        assertEquals(9f / 16, QuadUtil.getU(tip, 2));
        assertSame(GLASS, tip.getSprite());
        walls.clear();
        thin.addWall(walls, EnumFacing.NORTH);
        assertEquals(1, walls.size());
        assertEquals(.5f, QuadUtil.positionComponent(walls.getFirst(), 0, 2));
    }

    @Test
    void recognizesTheVanillaPostWithGeneralOrCulledCaps() {
        var state = Blocks.GLASS_PANE.getDefaultState();
        var sides = List.of(wall(EnumFacing.NORTH, 7, 7, 9), wall(EnumFacing.SOUTH, 9, 7, 9),
                wall(EnumFacing.WEST, 7, 7, 9), wall(EnumFacing.EAST, 9, 7, 9));
        var top = cap(EnumFacing.UP, 16);
        var bottom = cap(EnumFacing.DOWN, 0);
        var general = new ArrayList<>(sides);
        general.add(top);
        general.add(bottom);
        var unculled = LegacyGlassPane.identify(state, Set.of(), general, face -> List.of());
        var split = LegacyGlassPane.identify(state, Set.of(), sides,
                face -> face == EnumFacing.UP ? List.of(top) : face == EnumFacing.DOWN ? List.of(bottom) : List.of());
        assertNotNull(unculled);
        assertNotNull(split);
        assertSame(unculled.connections(), split.connections());
        general.set(1, general.getFirst());
        assertNull(LegacyGlassPane.identify(state, Set.of(), general, face -> List.of()));
        general.set(1, sides.get(1));
        assertNotNull(LegacyGlassPane.identify(state, Set.of(), general, face -> List.of()));
    }

    @Test
    void leavesOverriddenModelsAndAlteredRuntimeMeshAlone() {
        var state = Blocks.GLASS_PANE.getDefaultState();
        var quads = new ArrayList<>(List.of(wall(EnumFacing.NORTH, 7, 7, 9), wall(EnumFacing.SOUTH, 9, 7, 9),
                wall(EnumFacing.WEST, 7, 7, 9), wall(EnumFacing.EAST, 9, 7, 9), cap(EnumFacing.UP, 16),
                cap(EnumFacing.DOWN, 0)));
        assertNull(LegacyGlassPane.identify(state, Set.of("glass_pane"), quads, face -> List.of()));
        quads.set(0, wall(EnumFacing.NORTH, 7, 6, 10));
        assertNull(LegacyGlassPane.identify(state, Set.of(), quads, face -> List.of()));
    }

    @Test
    void crossCapCoversTheCenterOnceAndReachesAllArms() {
        var model = new LegacyGlassPane.Model(new LegacyGlassPane.Connections(true, true, true, true),
                true, DefaultVertexFormats.BLOCK, GLASS, RIM);
        var quads = new ArrayList<BakedQuad>();
        model.addThickCap(quads, EnumFacing.UP);

        assertEquals(1, covering(quads, .5f, .5f));
        assertEquals(1, covering(quads, .25f, .5f));
        assertEquals(1, covering(quads, .75f, .5f));
        assertEquals(1, covering(quads, .5f, .25f));
        assertEquals(1, covering(quads, .5f, .75f));
        assertEquals(0, covering(quads, .25f, .25f));
    }

    @Test
    void differentDyesKeepTheirCommonSeam() {
        var pane = Blocks.STAINED_GLASS_PANE.getDefaultState();
        var red = pane.withProperty(BlockStainedGlassPane.COLOR, EnumDyeColor.RED);
        var blue = pane.withProperty(BlockStainedGlassPane.COLOR, EnumDyeColor.BLUE);
        assertTrue(LegacyGlassPane.separatesDyes(red, blue));
        assertFalse(LegacyGlassPane.separatesDyes(red, red));
        assertFalse(LegacyGlassPane.separatesDyes(red, Blocks.GLASS_PANE.getDefaultState()));
    }

    @Test
    void compactCtmKeepsTheSameDiffuseLightingAcrossPaneWallRows() {
        var processor = compactPaneProcessor(newTiles());
        var model = new LegacyGlassPane.Model(new LegacyGlassPane.Connections(false, false, true, true),
                false, DefaultVertexFormats.BLOCK, GLASS, RIM);
        var walls = new ArrayList<BakedQuad>();
        model.addWall(walls, EnumFacing.NORTH);
        var input = walls.getFirst();
        var world = new PaneWall();

        for (int y : new int[]{0, 1, -1}) {
            var pos = new BlockPos(0, y, 0);
            var state = world.getBlockState(pos);
            var context = new ProcessingContextImpl();
            processor.processQuad(input, GLASS, world, pos, state, state, 0, 0, context);
            assertFalse(context.getExtraQuads().isEmpty(), "No connected texture in row " + y);
            for (var output : context.getExtraQuads()) {
                assertEquals(input.shouldApplyDiffuseLighting(), output.shouldApplyDiffuseLighting(),
                        "CTM changed directional shading in row " + y);
            }
        }
    }

    @Test
    void compactCtmTexturesBothSidesOfEachHalfWidthPaneEnd() {
        var tiles = newTiles();
        var processor = compactPaneProcessor(tiles);
        var world = new PaneWall();

        for (int x : new int[]{-1, 1}) {
            var pos = new BlockPos(x, 0, 0);
            var state = world.getBlockState(pos);
            var connections = new LegacyGlassPane.Connections(false, false, x > 0, x < 0);
            var model = new LegacyGlassPane.Model(connections, false, DefaultVertexFormats.BLOCK, GLASS, RIM);

            for (var face : List.of(EnumFacing.NORTH, EnumFacing.SOUTH)) {
                var walls = new ArrayList<BakedQuad>();
                model.addWall(walls, face);
                var input = walls.getFirst();
                var context = new ProcessingContextImpl();
                var result = processor.processQuad(input, GLASS, world, pos, state, state, 0, 0, context);

                assertEquals(QuadProcessor.ProcessingResult.NEXT_PASS_PER_QUAD, result);
                var parts = context.getExtraQuads();
                assertEquals(2, parts.size());
                for (var part : parts) {
                    assertSame(tiles[2], part.getSprite(), "The vertical strip tile keeps the outer side border");
                    assertTrue(spans(part, x < 0 ? .75f : .25f, 0));
                    assertFalse(spans(part, x < 0 ? .25f : .75f, 0));
                    assertEquals(input.shouldApplyDiffuseLighting(), part.shouldApplyDiffuseLighting());
                }
                assertTrue(spans(parts.getFirst(), .75f, 1));
                assertTrue(spans(parts.getLast(), .25f, 1));
            }
        }
    }

    private static TextureAtlasSprite[] newTiles() {
        var tiles = new TextureAtlasSprite[5];
        for (int tile = 0; tile < tiles.length; tile++) {
            tiles[tile] = new Sprite("test:tile_" + tile);
        }
        return tiles;
    }

    @Test
    void compactOverlayLeavesDefaultQuadrantsEmpty() {
        var tiles = newTiles();
        tiles[2] = null;
        var processor = compactPaneProcessor(tiles, "overlay");
        var world = new PaneWall();
        var pos = new BlockPos(-1, 0, 0);
        var state = world.getBlockState(pos);
        var model = new LegacyGlassPane.Model(new LegacyGlassPane.Connections(false, false, false, true),
                false, DefaultVertexFormats.BLOCK, GLASS, RIM);
        var walls = new ArrayList<BakedQuad>();
        model.addWall(walls, EnumFacing.NORTH);
        var context = new ProcessingContextImpl();
        assertEquals(QuadProcessor.ProcessingResult.STOP,
                processor.processQuad(walls.getFirst(), GLASS, world, pos, state, state, 0, 0, context));
        assertTrue(context.getExtraQuads().isEmpty());
    }

    private static QuadProcessor compactPaneProcessor(TextureAtlasSprite[] tiles) {
        return compactPaneProcessor(tiles, "-1");
    }

    private static QuadProcessor compactPaneProcessor(TextureAtlasSprite[] tiles, String renderPass) {
        ProcessingDataKeys.init();
        var values = new Properties();
        values.setProperty("matchBlocks", "glass_pane");
        values.setProperty("connect", "sides");
        values.setProperty("tiles", "0-4");
        values.setProperty("renderPass", renderPass);
        var properties = new OrientedConnectingCtmProperties(values,
                new ResourceLocation("mcpatcher/ctm/glass/glasspane.properties"), "Test pack", 0, null, "compact");
        properties.init();
        return new CompactQuadProcessor.Factory().createProcessor(properties, tiles);
    }

    private static long covering(List<BakedQuad> quads, float x, float z) {
        return quads.stream().filter(quad -> spans(quad, x, 0) && spans(quad, z, 2)).count();
    }

    private static boolean spans(BakedQuad quad, float coordinate, int axis) {
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        for (int vertex = 0; vertex < 4; vertex++) {
            float value = QuadUtil.positionComponent(quad, vertex, axis);
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        return coordinate > min && coordinate < max;
    }

    private static BakedQuad wall(EnumFacing side, int plane, int lo, int hi) {
        if (side.getAxis() == EnumFacing.Axis.X) {
            return quad(side, GLASS, plane, 0, lo, plane, 0, hi, plane, 16, hi, plane, 16, lo);
        }
        return quad(side, GLASS, lo, 0, plane, hi, 0, plane, hi, 16, plane, lo, 16, plane);
    }

    private static BakedQuad cap(EnumFacing side, int y) {
        return quad(side, RIM, 7, y, 7, 9, y, 7, 9, y, 9, 7, y, 9);
    }

    private static BakedQuad quad(EnumFacing side, TextureAtlasSprite sprite, int... positions) {
        var format = DefaultVertexFormats.BLOCK;
        int stride = format.getIntegerSize();
        int[] data = new int[4 * stride];
        for (int i = 0; i < 4; i++) {
            for (int a = 0; a < 3; a++) data[i * stride + a] = Float.floatToRawIntBits(positions[i * 3 + a] / 16f);
        }
        return new BakedQuad(data, -1, side, sprite, true, format);
    }

    private static float rightmostX(BakedQuad quad) {
        float result = 0;
        for (int i = 0; i < 4; i++) result = Math.max(result, QuadUtil.positionComponent(quad, i, 0));
        return result;
    }

    private static final class Sprite extends TextureAtlasSprite {
        private Sprite(String name) {
            super(name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(16, 16, 0, 0, false);
        }

        @Override
        public float getInterpolatedU(double u) {
            return (float) u / 16;
        }

        @Override
        public float getInterpolatedV(double v) {
            return (float) v / 16;
        }
    }

    private static final class PaneWall implements IBlockAccess {
        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return pos.getZ() == 0 && Math.abs(pos.getX()) <= 1 && Math.abs(pos.getY()) <= 1
                    ? Blocks.GLASS_PANE.getDefaultState() : Blocks.AIR.getDefaultState();
        }

        @Override public boolean isAirBlock(BlockPos pos) { return getBlockState(pos).getBlock() == Blocks.AIR; }
        @Override public TileEntity getTileEntity(BlockPos pos) { throw new UnsupportedOperationException(); }
        @Override public int getCombinedLight(BlockPos pos, int lightValue) { throw new UnsupportedOperationException(); }
        @Override public Biome getBiome(BlockPos pos) { throw new UnsupportedOperationException(); }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { throw new UnsupportedOperationException(); }
        @Override public WorldType getWorldType() { throw new UnsupportedOperationException(); }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean defaultValue) { return false; }
    }
}
