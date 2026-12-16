package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.render.terrain.FluidRenderHeight;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.fluids.BlockFluidBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockFluidBase.class)
public abstract class MixinBlockFluidBaseRenderHeight {
    @Inject(method = "getFluidHeightForRender", at = @At("RETURN"), cancellable = true, remap = false)
    private void actinium$sanitizeRenderHeight(IBlockAccess world, BlockPos pos, IBlockState up,
                                               CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(FluidRenderHeight.sanitize((BlockFluidBase) (Object) this, world, pos, cir.getReturnValueF()));
    }
}
