package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.IBakedModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderItem.class)
public abstract class MixinRenderItemDroppedInstancing {
    @Inject(method = "renderEffect(Lnet/minecraft/client/renderer/block/model/IBakedModel;)V", at = @At("HEAD"), cancellable = true)
    private void actinium$skipDisabledDroppedItemGlint(IBakedModel model, CallbackInfo ci) {
        if (!DroppedItemInstancer.shouldRenderEffect()) {
            ci.cancel();
        }
    }
}
