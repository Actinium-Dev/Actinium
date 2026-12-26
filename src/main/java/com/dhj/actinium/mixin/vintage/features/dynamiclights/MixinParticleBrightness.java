package com.dhj.actinium.mixin.vintage.features.dynamiclights;

import com.dhj.actinium.mixinterface.features.iris.ParticleRenderData;
import com.dhj.actinium.render.dynamiclights.DynamicLights;
import com.dhj.actinium.render.particle.ParticleLightPosition;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDescriptorRegistry;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.particle.Particle;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Particle.class)
public abstract class MixinParticleBrightness implements ParticleRenderData {
    /** Reused only by the verified vanilla allocation site. */
    @Unique private BlockPos actinium$lastLightPosition;
    /** Shared by all instances of this particle class. */
    @Unique private ParticleDescriptorRegistry.Binding actinium$binding;

    @Override
    public final BlockPos actinium$lightPosition(double x, double y, double z) {
        return actinium$lastLightPosition = ParticleLightPosition.at(actinium$lastLightPosition, x, y, z);
    }

    @Override
    public final ParticleDescriptorRegistry.Binding actinium$descriptorBinding() {
        return actinium$binding;
    }

    @Override
    public final void actinium$setDescriptorBinding(ParticleDescriptorRegistry.Binding binding) {
        actinium$binding = binding;
    }

    @WrapOperation(
        method = "getBrightnessForRender(F)I",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getCombinedLight(Lnet/minecraft/util/math/BlockPos;I)I")
    )
    private int actinium$mergeParticleBrightness(World world, BlockPos pos, int minimum, Operation<Integer> original) {
        return DynamicLights.merge(world, pos, original.call(world, pos, minimum));
    }
}
