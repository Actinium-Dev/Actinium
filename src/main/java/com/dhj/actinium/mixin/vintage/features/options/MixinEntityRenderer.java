package com.dhj.actinium.mixin.vintage.features.options;

import com.dhj.actinium.render.terrain.fog.LavaFog;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.settings.GameSettings;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.dhj.actinium.runtime.ActiniumRuntime;

@Mixin(EntityRenderer.class)
public class MixinEntityRenderer {
    /**
     * Skips the pass while no view entity exists: renderWorld backfills it from the player, but the
     * world can render for a few frames before the player is assigned, and every consumer in the
     * pass (updateFogColor first) dereferences it without a null check.
     */
    @Inject(method = "renderWorldPass(IFJ)V", at = @At("HEAD"), cancellable = true)
    private void actinium$skipWorldPassWithoutViewEntity(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        if (Minecraft.getMinecraft().getRenderViewEntity() == null) {
            ci.cancel();
        }
    }

    // Keep the reset on the entry point: BetterFps can disable fog and return without calling the body.
    @Inject(method = "setupFog(IF)V", at = @At("HEAD"), require = 1, allow = 1)
    private void actinium$clearViewFog(int fogMode, float partialTicks, CallbackInfo ci) {
        GLSMFog.clearViewFog();
    }

    @Dynamic("BetterFps 1.4.8 moves the original fog branches to a_BetterFps when fog is disabled")
    @Inject(
        method = {"setupFog(IF)V", "a_BetterFps(IF)V"},
        slice = @Slice(
            from = @At(value = "FIELD", target = "Lnet/minecraft/init/MobEffects;BLINDNESS:Lnet/minecraft/potion/Potion;",
                opcode = Opcodes.GETSTATIC, ordinal = 0),
            to = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/EntityRenderer;cloudFog:Z",
                opcode = Opcodes.GETFIELD)
        ),
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;setFog(Lnet/minecraft/client/renderer/GlStateManager$FogMode;)V",
            shift = At.Shift.AFTER),
        require = 1,
        allow = 1
    )
    private void actinium$markBlindnessFog(int fogMode, float partialTicks, CallbackInfo ci) {
        GLSMFog.markBlindnessFog();
    }

    @Dynamic("BetterFps 1.4.8 moves the original fog branches to a_BetterFps when fog is disabled")
    @Inject(
        method = {"setupFog(IF)V", "a_BetterFps(IF)V"},
        slice = @Slice(from = @At(value = "FIELD",
            target = "Lnet/minecraft/block/material/Material;LAVA:Lnet/minecraft/block/material/Material;",
            opcode = Opcodes.GETSTATIC)),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;setFogDensity(F)V",
            shift = At.Shift.AFTER),
        require = 1,
        allow = 1
    )
    private void actinium$applyModernLavaFog(int fogMode, float partialTicks, CallbackInfo ci) {
        LavaFog.apply(Minecraft.getMinecraft().getRenderViewEntity());
    }

    @Redirect(method = "renderRainSnow", at = @At(value = "FIELD", target = "Lnet/minecraft/client/settings/GameSettings;fancyGraphics:Z", opcode = Opcodes.GETFIELD))
    private boolean redirectGetFancyWeather(GameSettings instance) {
        return ActiniumRuntime.options().quality.weatherQuality.isFancy(Minecraft.getMinecraft().gameSettings.fancyGraphics);
    }

    @Redirect(method = "addRainParticles", at = @At(value = "FIELD", target = "Lnet/minecraft/client/settings/GameSettings;fancyGraphics:Z", opcode = Opcodes.GETFIELD))
    private boolean redirectGetFancyWeatherParticles(GameSettings instance) {
        return ActiniumRuntime.options().quality.weatherQuality.isFancy(Minecraft.getMinecraft().gameSettings.fancyGraphics);
    }
}