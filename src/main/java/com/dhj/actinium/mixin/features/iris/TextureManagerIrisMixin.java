package com.dhj.actinium.mixin.features.iris;

import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureManager.class)
public abstract class TextureManagerIrisMixin {
    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void actinium$onTextureReload(IResourceManager resources, CallbackInfo ci) {
        CapturedRenderingState.INSTANCE.incrementTextureReloadCount();
    }
}
