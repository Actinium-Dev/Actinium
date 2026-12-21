package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A cancelled draw skips the normal return hook and must close its own item frame. */
@Mixin(RenderItem.class)
public abstract class MixinRenderItemDroppedInstancing {

    @Inject(
        method = "renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/IBakedModel;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void actinium$instanceDroppedItem(ItemStack stack, IBakedModel model, CallbackInfo ci) {
        final RenderItem renderItem = (RenderItem) (Object) this;
        if (DroppedItemInstancer.renderItemPart(renderItem::renderQuads, renderItem.itemColors, stack, model)
            == DroppedItemInstancer.SKIP) {
            DroppedItemInstancer.endPart();
            ci.cancel();
        }
    }

    @Inject(
        method = "renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/IBakedModel;)V",
        at = @At("RETURN")
    )
    private void actinium$reportDroppedItemDraw(ItemStack stack, IBakedModel model, CallbackInfo ci) {
        DroppedItemInstancer.endPart();
    }

    @Inject(method = "renderEffect(Lnet/minecraft/client/renderer/block/model/IBakedModel;)V", at = @At("HEAD"), cancellable = true)
    private void actinium$skipDisabledDroppedItemGlint(IBakedModel model, CallbackInfo ci) {
        if (!DroppedItemInstancer.shouldRenderEffect()) {
            ci.cancel();
        }
    }
}
