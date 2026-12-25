package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.mixinterface.features.iris.ParticleIdSource;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.particle.ParticleDigging;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleDigging.class)
public abstract class ParticleDiggingIdMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void actinium$storeSourceState(World world, double x, double y, double z, double vx, double vy, double vz,
                                           IBlockState state, CallbackInfo ci) {
        ParticleIds.tagDigging((ParticleIdSource) this, state);
    }
}
