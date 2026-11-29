package com.dhj.actinium.mixin.resourcepack.entity;

import com.dhj.actinium.resourcepack.cem.ResourcePackModels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.entity.RenderEnderCrystal;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderEnderCrystal.class)
public abstract class CemEnderCrystalTextureMixin {
    @WrapOperation(method = "doRender(Lnet/minecraft/entity/item/EntityEnderCrystal;DDDFF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/RenderEnderCrystal;bindTexture(Lnet/minecraft/util/ResourceLocation;)V", ordinal = 0))
    private void actinium$customModelTexture(RenderEnderCrystal renderer, ResourceLocation texture, Operation<Void> original) {
        original.call(renderer, ResourcePackModels.texture(renderer, texture));
    }
}
