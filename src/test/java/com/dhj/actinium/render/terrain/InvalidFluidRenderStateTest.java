package com.dhj.actinium.render.terrain;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvalidFluidRenderStateTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, -1})
    void rejectsNegativeFluidAmountsBeforeExtendedStateCalculation(int direction) {
        ResourceLocation texture = new ResourceLocation("minecraft", "blocks/water_still");
        Fluid liquid = new Fluid("actinium_invalid_state_" + direction, texture, texture)
                .setDensity(direction * 1000).setGaseous(direction < 0);
        FluidRegistry.registerFluid(liquid);
        BlockFluidBase block = new BlockFluidClassic(liquid, Material.WATER).setQuantaPerBlock(6);
        IBlockState invalid = block.getDefaultState().withProperty(BlockFluidBase.LEVEL, 7);
        HiddenFluidTopsTest.Pool pool = new HiddenFluidTopsTest.Pool(Blocks.STONE.getDefaultState(), direction);
        pool.set(8, 0, 8, invalid);
        for (int x = 7; x <= 9; x++) {
            for (int z = 7; z <= 9; z++) {
                pool.set(x, direction, z, Blocks.AIR.getDefaultState());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> block.getExtendedState(invalid, pool, pool.center));
        assertTrue(InvalidFluidRenderState.shouldSkip(invalid, pool, pool.center));
        assertSame(invalid, pool.getBlockState(pool.center));

        IBlockState valid = invalid.withProperty(BlockFluidBase.LEVEL, 5);
        pool.set(8, 0, 8, valid);
        assertFalse(InvalidFluidRenderState.shouldSkip(valid, pool, pool.center));
        IExtendedBlockState rendered = (IExtendedBlockState) block.getExtendedState(valid, pool, pool.center);
        for (var corner : BlockFluidBase.LEVEL_CORNERS) {
            assertTrue(Float.isFinite(rendered.getValue(corner)));
            assertTrue(rendered.getValue(corner) > 0);
        }
        assertSame(valid, pool.getBlockState(pool.center));

        var solid = pool.center.west();
        IBlockState solidState = pool.getBlockState(solid);
        assertEquals(Blocks.STONE, solidState.getBlock());
        assertFalse(InvalidFluidRenderState.shouldSkip(solidState, pool, solid));
        assertTrue(block.getFluidHeightForRender(pool, solid, Blocks.AIR.getDefaultState()) < 0);
        assertFalse(InvalidFluidRenderState.shouldSkip(invalid, pool, solid));
    }
}
