package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.ResourcePackLoadingScreens;
import net.minecraft.client.Minecraft;
import net.minecraft.world.WorldSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MixinLoadingNewWorld {
    @Inject(method = "launchIntegratedServer", at = @At("HEAD"))
    private void actinium$initialDimension(String folder, String worldName, WorldSettings settings, CallbackInfo ci) {
        ResourcePackLoadingScreens.setDimension(0);
    }
}
