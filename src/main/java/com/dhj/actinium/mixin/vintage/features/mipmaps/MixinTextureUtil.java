package com.dhj.actinium.mixin.vintage.features.mipmaps;

import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TextureUtil.class, priority = 900)
public class MixinTextureUtil {
    @Inject(method = "blendColors", at = @At("HEAD"), cancellable = true)
    private static void actinium$blendColors(int one, int two, int three, int four, boolean checkAlpha,
                                             CallbackInfoReturnable<Integer> cir) {
        if (ActiniumRuntime.options().quality.mipmapGeneration == MipmapGeneration.CELERITAS) {
            cir.setReturnValue(MipmapStrategy.blend(one, two, three, four));
        }
    }
}
