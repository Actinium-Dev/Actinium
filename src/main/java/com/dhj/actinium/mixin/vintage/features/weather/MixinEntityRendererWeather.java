package com.dhj.actinium.mixin.vintage.features.weather;

import com.dhj.actinium.render.WeatherRenderer;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public class MixinEntityRendererWeather {

    @WrapMethod(method = "renderRainSnow(F)V")
    private void actinium$weatherIds(float partialTicks, Operation<Void> original) {
        final boolean savedMaterial = ParticleIds.push();
        try {
            if (savedMaterial) ParticleIds.bind(0);
            original.call(partialTicks);
        } finally {
            ParticleIds.pop(savedMaterial);
        }
    }

    @WrapOperation(method = "renderRainSnow(F)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/texture/TextureManager;bindTexture(Lnet/minecraft/util/ResourceLocation;)V"), require = 2)
    private void actinium$vanillaWeatherIds(TextureManager textures, ResourceLocation texture, Operation<Void> original) {
        original.call(textures, texture);
        ParticleIds.bindWeather(texture);
    }

    @Inject(method = "renderWorld(FJ)V", at = @At("HEAD"))
    private void actinium$beginWeatherFrame(float partialTicks, long finishTimeNano, CallbackInfo ci) {
        WeatherRenderer.beginFrame();
    }

    @Inject(method = "renderRainSnow(F)V", at = @At("HEAD"), cancellable = true)
    private void actinium$renderRainSnow(float partialTicks, CallbackInfo ci) {
        if (WeatherRenderer.render(partialTicks)) {
            ci.cancel();
        }
    }
}
