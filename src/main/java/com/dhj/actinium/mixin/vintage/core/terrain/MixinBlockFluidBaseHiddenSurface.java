package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.render.terrain.HiddenFluidTops;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.fluids.BlockFluidBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockFluidBase.class)
public abstract class MixinBlockFluidBaseHiddenSurface {
    @Shadow(remap = false) protected int densityDir;

    @Inject(method = "shouldSideBeRendered", at = @At("RETURN"), cancellable = true)
    private void actinium$cullCoveredSurface(IBlockState state, IBlockAccess world, BlockPos pos,
                                            EnumFacing side, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && HiddenFluidTops.shouldCull(world, state, pos, side, -densityDir)) {
            cir.setReturnValue(false);
        }
    }
}
