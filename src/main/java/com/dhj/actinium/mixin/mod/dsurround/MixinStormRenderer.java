package com.dhj.actinium.mixin.mod.dsurround;

import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds.Precipitation;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;

@Mixin(targets = "org.orecruncher.dsurround.client.renderer.weather.StormRenderer", remap = false)
public abstract class MixinStormRenderer {
    @Shadow private static ResourceLocation effectTexture;

    @Invoker("closeRender")
    private static void actinium$closeWeatherBatch() {
        throw new AssertionError();
    }

    @Group(name = "actinium$stormRender", min = 1, max = 1)
    @WrapMethod(method = "render(Lnet/minecraft/client/renderer/EntityRenderer;F)V", expect = 0)
    private void actinium$preserveParticleIdsV3(EntityRenderer renderer, float partialTicks, Operation<Void> original) {
        actinium$renderWithParticleIds(original, renderer, partialTicks);
    }

    @Group(name = "actinium$stormRender")
    @WrapMethod(method = "render(Lnet/minecraft/client/renderer/EntityRenderer;FZ)V", expect = 0)
    private void actinium$preserveParticleIdsV4(EntityRenderer renderer, float partialTicks, boolean dustOnly,
                                                 Operation<Void> original) {
        actinium$renderWithParticleIds(original, renderer, partialTicks, dustOnly);
    }

    private static void actinium$renderWithParticleIds(Operation<Void> original, Object... args) {
        final boolean saved = ParticleIds.push();
        try {
            original.call(args);
        } finally {
            ParticleIds.pop(saved);
        }
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE",
        target = "Lorg/orecruncher/dsurround/client/weather/Weather$Properties;getDustTexture()Lnet/minecraft/util/ResourceLocation;"))
    private ResourceLocation actinium$markDust(ResourceLocation texture, @Share("dust") LocalBooleanRef dust) {
        dust.set(true);
        return texture;
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", ordinal = 0,
        target = "Lorg/orecruncher/dsurround/client/renderer/weather/StormRenderer;setupForRender(Lnet/minecraft/util/ResourceLocation;)V"))
    private void actinium$rainBatch(ResourceLocation texture, Operation<Void> original,
                                     @Share("precipitation") LocalRef<Precipitation> previous) {
        actinium$beginWeatherBatch(texture, original, previous, Precipitation.RAIN);
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lorg/orecruncher/dsurround/client/renderer/weather/StormRenderer;setupForRender(Lnet/minecraft/util/ResourceLocation;)V"))
    private void actinium$snowOrDustBatch(ResourceLocation texture, Operation<Void> original,
                                           @Share("precipitation") LocalRef<Precipitation> previous,
                                           @Share("dust") LocalBooleanRef dust) {
        final Precipitation precipitation = dust.get() ? Precipitation.DUST : Precipitation.SNOW;
        dust.set(false);
        actinium$beginWeatherBatch(texture, original, previous, precipitation);
    }

    private static void actinium$beginWeatherBatch(ResourceLocation texture, Operation<Void> original,
                                                   LocalRef<Precipitation> previous, Precipitation precipitation) {
        final boolean idChanged = previous.get() != precipitation && ParticleIds.programReadsMaterial();
        if (idChanged && previous.get() != null && effectTexture == texture) {
            actinium$closeWeatherBatch();
        }
        original.call(texture);
        if (idChanged) {
            ParticleIds.bindWeather(precipitation);
            previous.set(precipitation);
        }
    }
}
