package com.dhj.actinium.compat.farmersfuturedelight;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.init.Blocks;

public final class FarmersFutureDelightProbe {
    private static final PropertyBool WET = PropertyBool.create("waterlogged");

    private FarmersFutureDelightProbe() {
    }

    public static void checkWaterloggedProperty() {
        Block block = new Block(Material.PLANTS) {
            @Override
            protected BlockStateContainer createBlockState() {
                return new BlockStateContainer(this, PropertyInteger.create("age", 0, 3), WET);
            }
        };
        var dry = block.getDefaultState().withProperty(WET, false);
        if (FarmersFutureDelightCompat.carriesWaterloggedProperty(dry)
                || !FarmersFutureDelightCompat.carriesWaterloggedProperty(dry.withProperty(WET, true))
                || FarmersFutureDelightCompat.carriesWaterloggedProperty(Blocks.STONE.getDefaultState())
                || FarmersFutureDelightCompat.carriesWaterloggedProperty(null)) {
            throw new AssertionError("Expected only the wet state with the named property to be waterlogged");
        }
    }
}
