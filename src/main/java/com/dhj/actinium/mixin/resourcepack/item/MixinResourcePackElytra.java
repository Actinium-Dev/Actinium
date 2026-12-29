package com.dhj.actinium.mixin.resourcepack.item;

import com.dhj.actinium.render.iris.InlineGlintRendering;
import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelElytra;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerElytra;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LayerElytra.class)
abstract class MixinResourcePackElytra {
    @WrapOperation(method = "doRenderLayer", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/entity/RenderLivingBase;bindTexture(Lnet/minecraft/util/ResourceLocation;)V"))
    private void actinium$elytraTexture(RenderLivingBase<?> renderer, ResourceLocation texture, Operation<Void> original,
                                        @Local ItemStack stack) {
        original.call(renderer, ItemPackRendering.elytra(stack, texture));
    }

    @WrapOperation(method = "doRenderLayer", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/model/ModelElytra;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private void actinium$elytraModel(ModelElytra model, Entity entity, float swing, float amount, float age,
                                      float yaw, float pitch, float scale, Operation<Void> original,
                                      @Local ItemStack stack, @Share("inlineGlint") LocalBooleanRef inline) {
        inline.set(InlineGlintRendering.drawElytra(stack,
            () -> original.call(model, entity, swing, amount, age, yaw, pitch, scale)));
    }

    @WrapOperation(method = "doRenderLayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/item/ItemStack;isItemEnchanted()Z"))
    private boolean actinium$elytraEffect(ItemStack stack, Operation<Boolean> original,
                                         @Share("inlineGlint") LocalBooleanRef inline) {
        return !inline.get() && ItemPackRendering.shouldDrawEquipmentGlint(stack, original.call(stack));
    }

    @WrapOperation(method = "doRenderLayer", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/entity/layers/LayerArmorBase;renderEnchantedGlint(Lnet/minecraft/client/renderer/entity/RenderLivingBase;Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/client/model/ModelBase;FFFFFFF)V"))
    private void actinium$elytraGlint(RenderLivingBase<?> renderer, EntityLivingBase entity, ModelBase model, float swing,
                                     float amount, float partial, float age, float yaw, float pitch, float scale,
                                     Operation<Void> original, @Local ItemStack stack) {
        if (!ItemPackRendering.drawEquipmentGlint(stack, () -> model.render(entity, swing, amount, age, yaw, pitch, scale))) {
            original.call(renderer, entity, model, swing, amount, partial, age, yaw, pitch, scale);
        }
    }
}
