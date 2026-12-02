package com.dhj.actinium.mixin.resourcepack.entity;

import com.dhj.actinium.resourcepack.cem.CemRenderContext;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.layers.LayerEnderDragonEyes;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LayerEnderDragonEyes.class)
public abstract class CemDragonEyesMixin {
    @WrapOperation(method = "doRenderLayer(Lnet/minecraft/entity/boss/EntityDragon;FFFFFFF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private void actinium$eyeOverlay(ModelBase model, Entity entity, float limb, float speed, float age,
                                     float yaw, float pitch, float scale, Operation<Void> original) {
        CemRenderContext.eyes(() -> original.call(model, entity, limb, speed, age, yaw, pitch, scale));
    }
}
