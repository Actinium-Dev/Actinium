package com.dhj.actinium.render.terrain;

import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fluids.BlockFluidFinite;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HiddenFluidTopsTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void coveredSourcesCullButOpenWaterAndTransparentCoversRemain() {
        for (IBlockState fluid : new IBlockState[]{Blocks.WATER.getDefaultState(), Blocks.LAVA.getDefaultState()}) {
            Pool pool = new Pool(fluid, 1);
            assertTrue(HiddenFluidTops.isTopHidden(pool, fluid, pool.center, 1));
            pool.set(8, 1, 8, Blocks.AIR.getDefaultState());
            assertFalse(HiddenFluidTops.isTopHidden(pool, fluid, pool.center, 1));
            pool.set(8, 1, 8, Blocks.GLASS.getDefaultState());
            assertFalse(HiddenFluidTops.isTopHidden(pool, fluid, pool.center, 1));
        }
    }

    @Test
    void openingsAtEveryPositionInSearchWindowKeepSurface() {
        IBlockState fluid = Blocks.WATER.getDefaultState();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Pool pool = new Pool(fluid, 1);
                pool.set(8 + dx, 1, 8 + dz, Blocks.AIR.getDefaultState());
                assertFalse(HiddenFluidTops.isTopHidden(pool, fluid, pool.center, 1), dx + "," + dz);
            }
        }
    }

    @Test
    void shallowSourcesAndExposedNeighboursKeepSurface() {
        IBlockState source = Blocks.WATER.getDefaultState();
        for (int level = 1; level < 16; level++) {
            IBlockState shallow = source.withProperty(BlockLiquid.LEVEL, level);
            Pool pool = new Pool(shallow, 1);
            assertFalse(HiddenFluidTops.isTopHidden(pool, shallow, pool.center, 1));
            pool = new Pool(source, 1);
            pool.set(10, 0, 8, shallow);
            assertFalse(HiddenFluidTops.isTopHidden(pool, source, pool.center, 1));
        }
    }

    @Test
    void opaqueWallsDisconnectOpeningsAndFlowingWaterConnectsSources() {
        IBlockState source = Blocks.WATER.getDefaultState();
        Pool pool = new Pool(source, 1);
        for (int z = 6; z <= 10; z++) pool.set(9, 0, z, Blocks.STONE.getDefaultState());
        pool.set(10, 1, 8, Blocks.AIR.getDefaultState());
        assertTrue(HiddenFluidTops.isTopHidden(pool, source, pool.center, 1));
        pool.set(9, 0, 8, Blocks.FLOWING_WATER.getDefaultState());
        assertFalse(HiddenFluidTops.isTopHidden(pool, source, pool.center, 1));
    }

    @Test
    void forgeLiquidsGasesAndFiniteFluidsUseTheirSurfaceDirectionAndFullLevel() {
        ResourceLocation texture = new ResourceLocation("minecraft", "blocks/water_still");
        Fluid liquid = new Fluid("actinium_test_liquid", texture, texture);
        Fluid gas = new Fluid("actinium_test_gas", texture, texture).setDensity(-100).setGaseous(true);
        Fluid finite = new Fluid("actinium_test_finite", texture, texture);
        FluidRegistry.registerFluid(liquid);
        FluidRegistry.registerFluid(gas);
        FluidRegistry.registerFluid(finite);
        IBlockState[] fluids = {
                new BlockFluidClassic(liquid, Material.WATER).getDefaultState(),
                new BlockFluidClassic(gas, Material.WATER).getDefaultState(),
                new BlockFluidFinite(finite, Material.WATER).getDefaultState()
        };
        int[] directions = {1, -1, 1};
        for (int i = 0; i < fluids.length; i++) {
            Pool pool = new Pool(fluids[i], directions[i]);
            assertTrue(HiddenFluidTops.isTopHidden(pool, fluids[i], pool.center, directions[i]));
            pool.set(10, directions[i], 8, Blocks.GLASS.getDefaultState());
            assertFalse(HiddenFluidTops.isTopHidden(pool, fluids[i], pool.center, directions[i]));
        }
    }

    @Test
    void measurements() {
        IBlockState fluid = Blocks.WATER.getDefaultState();
        for (String scene : new String[]{"covered", "opening", "open", "shallow"}) {
            IBlockState state = scene.equals("shallow") ? fluid.withProperty(BlockLiquid.LEVEL, 3) : fluid;
            Pool pool = new Pool(state, 1);
            if (scene.equals("opening")) pool.set(8, 1, 8, Blocks.AIR.getDefaultState());
            if (scene.equals("open")) pool.fillCover(Blocks.AIR.getDefaultState());
            for (int warmup = 0; warmup < 400; warmup++) countHidden(pool, state);
            pool.reads = 0;
            int hidden = countHidden(pool, state);
            assertEquals(scene.equals("covered") ? 256 : scene.equals("opening") ? 231 : 0, hidden);
            long reads = pool.reads;
            long start = System.nanoTime();
            int total = 0;
            for (int sample = 0; sample < 1000; sample++) total += countHidden(pool, state);
            long elapsed = System.nanoTime() - start;
            System.out.printf("FLUID scene=%s candidates=256 hidden=%d reads=%d ns/section=%.0f checksum=%d%n",
                    scene, hidden, reads, elapsed / 1000.0, total);
        }
    }

    private static int countHidden(Pool pool, IBlockState state) {
        int hidden = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                pos.setPos(x, 64, z);
                if (HiddenFluidTops.isTopHidden(pool, state, pos, 1)) hidden++;
            }
        }
        return hidden;
    }

    static class Pool implements IBlockAccess {
        private final IBlockState[] states = new IBlockState[20 * 20 * 3];
        final BlockPos center = new BlockPos(8, 64, 8);
        private long reads;

        Pool(IBlockState fluid, int direction) {
            Arrays.fill(states, Blocks.STONE.getDefaultState());
            for (int x = -2; x < 18; x++) {
                for (int z = -2; z < 18; z++) set(x, 0, z, fluid);
            }
            for (int x = -2; x < 18; x++) {
                for (int z = -2; z < 18; z++) set(x, -direction, z, Blocks.AIR.getDefaultState());
            }
        }

        void set(int x, int y, int z, IBlockState state) {
            states[(y + 1) * 400 + (z + 2) * 20 + x + 2] = state;
        }

        void fillCover(IBlockState state) {
            for (int x = -2; x < 18; x++) {
                for (int z = -2; z < 18; z++) set(x, 1, z, state);
            }
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            reads++;
            return states[(pos.getY() - 63) * 400 + (pos.getZ() + 2) * 20 + pos.getX() + 2];
        }

        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public int getCombinedLight(BlockPos pos, int minimum) { return 0xF000F0; }
        @Override public boolean isAirBlock(BlockPos pos) { return getBlockState(pos).getBlock() == Blocks.AIR; }
        @Override public Biome getBiome(BlockPos pos) { return Biomes.PLAINS; }
        @Override public int getStrongPower(BlockPos pos, EnumFacing side) { return 0; }
        @Override public WorldType getWorldType() { return WorldType.DEFAULT; }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { return getBlockState(pos).isOpaqueCube(); }
    }
}
