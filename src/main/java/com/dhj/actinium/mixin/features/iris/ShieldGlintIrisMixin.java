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

@Mixin(TileEntityItemStackRenderer.class)
abstract class ShieldGlintIrisMixin {
    @WrapOperation(method = "renderByItem(Lnet/minecraft/item/ItemStack;F)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/model/ModelShield;render()V"))
    private void actinium$shieldGlint(ModelShield model, Operation<Void> original, @Local(argsOnly = true) ItemStack stack) {
        InlineGlintRendering.drawShield(stack, () -> original.call(model));
    }
}
