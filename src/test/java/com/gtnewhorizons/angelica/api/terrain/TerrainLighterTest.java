package com.gtnewhorizons.angelica.api.terrain;

import com.dhj.actinium.texture.SpriteExtension;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import net.coderbot.iris.celeritas.buffer.ShaderMaterialOverrideState;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainLighterTest {
    private static final float[] TOP = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};
    private static final float[] BACK = {0, 1, 0, 1, 1, 0, 1, 1, 1, 0, 1, 1};
    private final TerrainLighter lighter = new TerrainLighter();
    private final float[] brightness = new float[4];
    private final int[] light = new int[4];
    private Thread previous;

    @BeforeAll
    static void init() {
        Bootstrap.register();
    }

    @BeforeEach
    void bind() {
        previous = ClientRenderThread.get();
        ClientRenderThread.bind(Thread.currentThread());
    }

    @AfterEach
    void restore() {
        ClientRenderThread.bind(Thread.currentThread());
        lighter.close();
        ClientRenderThread.bind(previous);
    }

    @Test
    void bothPipelinesUseBlockLocalVerticesAcrossBoundariesAndEviction() {
        var access = new TestAccess(12, 5);
        try (var bake = lighter.reset(access)) {
            for (boolean smooth : new boolean[]{true, false}) {
                for (int section = -12; section <= 12; section++) {
                    BlockPos pos = new BlockPos(28_000_000 + section * 16, 79, -27_999_985);
                    for (BlockPos sample : new BlockPos[]{pos.west(), pos, pos.up(), pos.south()}) {
                        bake.light(TOP, sample, smooth, false, false, brightness, light);
                        for (int i = 0; i < 4; i++) {
                            assertEquals(access.getCombinedLight(sample.up(), 0), light[i]);
                            assertEquals(1f, brightness[i], 0.001f);
                        }
                    }
                }
            }
        }
    }

    @Test
    void onlySmoothLightingDarkensTheTwoCornersNextToASolidNeighbor() {
        BlockPos pos = new BlockPos(-1, 79, 15);
        try (var bake = lighter.reset(new TestAccess(10, 3, pos.up().east()))) {
            bake.light(TOP, pos, false, false, false, brightness, light);
            float[] flat = brightness.clone();
            bake.light(TOP, pos, true, false, false, brightness, light);
            for (int i = 0; i < 4; i++) {
                if (TOP[i * 3] == 1) assertTrue(brightness[i] < flat[i]);
                else assertEquals(flat[i], brightness[i], 0.001f);
            }
        }
    }

    @Test
    void aFailedBakeReleasesAccessAndInvalidatesCachedAo() {
        BlockPos pos = new BlockPos(-1, 63, 15);
        assertThrows(IllegalArgumentException.class, () -> {
            try (var bake = lighter.reset(new TestAccess(11, 3))) {
                bake.light(TOP, pos, true, false, false, brightness, light);
                bake.light(new float[3], pos, true, false, false, brightness, light);
            }
        });
        assertThrows(IllegalStateException.class, () -> lighter.light(TOP, pos, true, false, false, brightness, light));
        var replacement = new TestAccess(2, 9);
        try (var bake = lighter.reset(replacement)) {
            bake.light(TOP, pos, true, false, false, brightness, light);
            assertEquals(replacement.getCombinedLight(pos.up(), 0), light[0]);
        }
    }

    @Test
    void reversedFluidUsesOnlyTheImmediatelyPrecedingFaceOfTheSameBlock() {
        try (var bake = lighter.reset(new TestAccess(10, 0))) {
            bake.light(TOP, BlockPos.ORIGIN, false, true, true, brightness, light);
            float[] front = brightness.clone();
            bake.light(BACK, BlockPos.ORIGIN, false, true, true, brightness, light);
            assertArrayEquals(front, brightness);
            bake.light(TOP, BlockPos.ORIGIN, false, true, true, brightness, light);
            bake.light(BACK, BlockPos.ORIGIN.east(), false, true, true, brightness, light);
            assertTrue(brightness[0] < front[0]);
            bake.light(BACK, BlockPos.ORIGIN.east(), false, false, true, brightness, light);
            assertArrayEquals(front, brightness);
        }
    }

    @Test
    void nestedSpriteCaptureRequiresReverseCloseAndRejectsPrematureReplay() {
        var animated = new TestSprite(true);
        var still = new TestSprite(false);
        var outer = TerrainRendering.captureSprites();
        try (outer) {
            TerrainRendering.recordSprite(animated);
            var inner = TerrainRendering.captureSprites();
            try (inner) {
                TerrainRendering.recordSprite(animated);
                TerrainRendering.recordSprite(still);
                assertThrows(IllegalStateException.class, outer::close);
                assertThrows(IllegalStateException.class, inner::markUsed);
            }
            inner.markUsed();
            assertEquals(1, animated.marks);
            assertThrows(IllegalStateException.class, outer::markUsed);
        }
        outer.markUsed();
        assertEquals(2, animated.marks);
        assertEquals(0, still.marks);
    }

    private static final class TestSprite extends TextureAtlasSprite implements SpriteExtension {
        final boolean animated;
        int marks;

        TestSprite(boolean animated) {
            super("terrain_test");
            this.animated = animated;
        }

        @Override
        public boolean hasAnimationMetadata() {
            return animated;
        }

        @Override
        public void celeritas$markActive() {
            marks++;
        }

        @Override
        public boolean celeritas$shouldUpdate() {
            return marks > 0;
        }
    }

    @Test
    void rejectsUnbalancedDrawsAndOffThreadBakes() {
        assertThrows(IllegalStateException.class, TerrainRendering::endTerrainDraw);
        assertThrows(IllegalStateException.class, TerrainRendering::endOwnExtendedAttributes);
        ClientRenderThread.bind(null);
        assertThrows(IllegalStateException.class, () -> lighter.reset(new TestAccess(3, 2)));
        assertThrows(IllegalStateException.class, TerrainRendering::captureSprites);
        ClientRenderThread.bind(Thread.currentThread());
    }

    @Test
    void explicitMaterialBeatsBlockOnlyUntilCleared() {
        int previousId = ShaderMaterialOverrideState.getBlockId();
        try {
            ShaderMaterialOverrideState.setBlockId(51);
            assertEquals(51, TerrainRendering.getMaterialId(24));
            ShaderMaterialOverrideState.clear();
            assertEquals(24, TerrainRendering.getMaterialId(24));
        } finally {
            ShaderMaterialOverrideState.setBlockId(previousId);
        }
    }

    private record TestAccess(int sky, int block, BlockPos occluder) implements IBlockAccess {
        TestAccess(int sky, int block) {
            this(sky, block, null);
        }

        @Override
        public int getCombinedLight(BlockPos pos, int minimum) {
            int skyAtHeight = (sky + pos.getY()) & 15;
            return skyAtHeight << 20 | Math.max(block, minimum) << 4;
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return (pos.equals(occluder) ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        @Override
        public TileEntity getTileEntity(BlockPos pos) {
            return null;
        }

        @Override
        public boolean isAirBlock(BlockPos pos) {
            return !pos.equals(occluder);
        }

        @Override
        public Biome getBiome(BlockPos pos) {
            return Biomes.PLAINS;
        }

        @Override
        public int getStrongPower(BlockPos pos, EnumFacing direction) {
            return 0;
        }

        @Override
        public WorldType getWorldType() {
            return WorldType.DEFAULT;
        }

        @Override
        public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean defaultValue) {
            return pos.equals(occluder);
        }
    }
}
