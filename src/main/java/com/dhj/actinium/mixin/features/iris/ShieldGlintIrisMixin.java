package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.iris.InlineGlintRendering;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.tileentity.TileEntityItemStackRenderer;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(TileEntityItemStackRenderer.class)
abstract class ShieldGlintIrisMixin {
    // Coremods can replace the ModelShield.render() call inside renderByItem.
    @WrapMethod(method = "renderByItem(Lnet/minecraft/item/ItemStack;F)V")
    private void actinium$shieldGlint(ItemStack stack, float partialTicks, Operation<Void> original) {
        InlineGlintRendering.renderByItem(stack, partialTicks, original);
    }
}
