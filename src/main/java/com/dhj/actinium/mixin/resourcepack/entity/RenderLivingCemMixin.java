package com.dhj.actinium.mixin.resourcepack.entity;

import com.dhj.actinium.resourcepack.cem.CemRenderContext;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderLivingBase.class)
public abstract class RenderLivingCemMixin {
    @WrapOperation(method = "doRender(Lnet/minecraft/entity/EntityLivingBase;DDDFF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/ModelBase;setRotationAngles(FFFFFFLnet/minecraft/entity/Entity;)V"))
    private void actinium$captureAnimation(ModelBase model, float limb, float speed, float age, float yaw,
                                           float pitch, float scale, Entity entity, Operation<Void> original) {
        CemRenderContext.animation(limb, speed, age, yaw, pitch, scale);
        original.call(model, limb, speed, age, yaw, pitch, scale, entity);
    }
}
