package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.ResourcePackLoadingScreens;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.LoadingScreenRenderer;
import net.minecraft.client.renderer.Tessellator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LoadingScreenRenderer.class)
abstract class MixinLoadingProgress {
    @WrapOperation(method = "setLoadingProgress", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"))
    private void actinium$loadingBackground(Tessellator tessellator, Operation<Void> original) {
        if (!ResourcePackLoadingScreens.drawForProgress(tessellator)) {
            original.call(tessellator);
        }
    }
}
