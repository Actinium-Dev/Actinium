package com.dhj.actinium.mixin.resourcepack.entity;

import com.dhj.actinium.resourcepack.cem.ResourcePackModels;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Render.class)
public abstract class RenderCemTextureMixin {
    @ModifyExpressionValue(method = "bindEntityTexture",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/Render;getEntityTexture(Lnet/minecraft/entity/Entity;)Lnet/minecraft/util/ResourceLocation;"))
    private ResourceLocation actinium$customModelTexture(ResourceLocation original) {
        return ResourcePackModels.texture((Render<?>) (Object) this, original);
    }
}
