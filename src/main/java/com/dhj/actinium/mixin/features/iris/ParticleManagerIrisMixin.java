package com.dhj.actinium.mixin.features.iris;

import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import com.gtnewhorizons.angelica.rendering.particles.ParticleInstancer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ParticleManager.class)
public class ParticleManagerIrisMixin {
    @Inject(method = "spawnEffectParticle", at = @At("RETURN"))
    private void actinium$tagFactoryParticle(int id, double x, double y, double z, double vx, double vy, double vz,
                                             int[] arguments, CallbackInfoReturnable<Particle> cir) {
        ParticleIds.tagFactory(cir.getReturnValue(), id, arguments);
    }

    @WrapMethod(method = "renderParticles")
    private void actinium$renderParticles(Entity entity, float partialTicks, Operation<Void> original) {
        ParticleRunSplitter.renderPass(false, () -> original.call(entity, partialTicks));
    }

    @WrapMethod(method = "renderLitParticles")
    private void actinium$renderLitParticles(Entity entity, float partialTicks, Operation<Void> original) {
        ParticleRunSplitter.renderPass(true, () -> original.call(entity, partialTicks));
    }

    @Inject(
        method = "renderParticles",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/BufferBuilder;begin(ILnet/minecraft/client/renderer/vertex/VertexFormat;)V",
            shift = At.Shift.AFTER
        )
    )
    private void actinium$beginParticleRun(Entity entityIn, float partialTicks, CallbackInfo ci) {
        ParticleRunSplitter.beginRun();
        ParticleRunSplitter.beginBatching(true);
    }

    @Inject(
        method = "renderParticles",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"
        )
    )
    private void actinium$endParticleRun(Entity entityIn, float partialTicks, CallbackInfo ci) {
        ParticleInstancer.endLayer();
        DeferredDrawBatcher.exitAndFlush();
    }

    /**
     * Matches GTNH Angelica's notfine particle fix: avoid the first depth-mask disable in the vanilla
     * particle loop and leave depth state under the render pipeline's control.
     */
    @Redirect(
        method = "renderParticles",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;depthMask(Z)V", ordinal = 0)
    )
    private void actinium$skipFirstParticleDepthMask(boolean flag) {
    }
}
