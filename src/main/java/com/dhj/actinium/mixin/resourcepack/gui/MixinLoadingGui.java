package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.ResourcePackLoadingScreens;
import net.minecraft.client.gui.GuiScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiScreen.class)
abstract class MixinLoadingGui {
    @Inject(method = {"drawWorldBackground", "drawBackground"}, at = @At("HEAD"), cancellable = true)
    private void actinium$loadingBackground(int tint, CallbackInfo ci) {
        if (ResourcePackLoadingScreens.drawForGui((GuiScreen) (Object) this)) {
            ci.cancel();
        }
    }
}
