package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.iris.InlineGlintRendering;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.model.ModelShield;
import net.minecraft.client.renderer.tileentity.TileEntityItemStackRenderer;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;

@Mixin(TileEntityItemStackRenderer.class)
abstract class ShieldGlintIrisMixin {
    @Group(name = "actinium$shieldDraw", min = 1, max = 1)
    @WrapOperation(method = "renderByItem(Lnet/minecraft/item/ItemStack;F)V", expect = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/model/ModelShield;render()V"))
    private void actinium$shieldGlint(ModelShield model, Operation<Void> original, @Local(argsOnly = true) ItemStack stack) {
        InlineGlintRendering.drawShield(stack, model, original);
    }

    @Group(name = "actinium$shieldDraw")
    @WrapOperation(method = "renderByItem(Lnet/minecraft/item/ItemStack;F)V", expect = 0, at = @At(value = "INVOKE",
        target = "Lxy177/farmersfuturedelight/client/FFDBraveryClient;renderShield(Lnet/minecraft/client/model/ModelShield;Lnet/minecraft/item/ItemStack;)V",
        remap = false))
    private void actinium$ffdShield(ModelShield model, ItemStack stack, Operation<Void> original) {
        InlineGlintRendering.drawShieldWithOwnGlint(model, stack, original);
    }
}
