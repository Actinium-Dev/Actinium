package com.dhj.actinium.test.particle.fixture;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.particle.Particle;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Models a mod that changes the minimum light and post-processes both lightmap coordinates. */
@Mixin(value = Particle.class, priority = 1100)
abstract class ParticleLightWrapper {
    @WrapOperation(
        method = "getBrightnessForRender(F)I",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getCombinedLight(Lnet/minecraft/util/math/BlockPos;I)I")
    )
    private int fixture$adjustLight(World world, BlockPos pos, int minimum, Operation<Integer> original) {
        return original.call(world, pos, minimum + 3) + (1 << 20) + 1;
    }
}
