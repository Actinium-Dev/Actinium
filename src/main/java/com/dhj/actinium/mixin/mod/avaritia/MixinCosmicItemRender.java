package com.dhj.actinium.mixin.mod.avaritia;

import com.dhj.actinium.compat.avaritia.CosmicOverlay;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "morph.avaritia.client.render.item.CosmicItemRender", remap = false)
public abstract class MixinCosmicItemRender {
    @WrapOperation(method = "renderSimple", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lmorph/avaritia/client/render/item/CosmicItemRender;renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;Lnet/minecraft/item/ItemStack;)V"))
    private void actinium$drawMask(IBakedModel model, ItemStack stack, Operation<Void> draw) {
        CosmicOverlay.draw(AccessorShaderHelper.actinium$getCosmicShader(), true, () -> draw.call(model, stack));
    }
}
