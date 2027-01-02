package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.render.terrain.HiddenFluidTops;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockLiquid.class)
public abstract class MixinBlockLiquidHiddenSurface {
    @ModifyReturnValue(method = "shouldSideBeRendered", at = @At("RETURN"))
    private boolean actinium$cullCoveredSurface(boolean visible, IBlockState state, IBlockAccess world,
                                               BlockPos pos, EnumFacing side) {
        return visible && !HiddenFluidTops.shouldCull(world, state, pos, side, 1);
    }
}
