package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.ModelTextureBindings;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureManager.class)
public abstract class MixinTextureManager {

    @Inject(method = "bindTexture", at = @At("HEAD"), cancellable = true)
    private void actinium$collectLoadedMaterial(ResourceLocation location, CallbackInfo ci) {
        if (ModelTextureBindings.bindLoaded((TextureManager) (Object) this, location)) ci.cancel();
    }

    @Inject(method = "bindTexture", at = @At("RETURN"))
    private void actinium$trackBind(ResourceLocation location, CallbackInfo ci) {
        ModelPartBatcher.onTextureBind(location, DeferredTextureBinding.modelTexture(GLStateManager.ctx()));
    }
}
