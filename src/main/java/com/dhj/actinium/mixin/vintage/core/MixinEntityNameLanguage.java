package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.render.entity.EntityNames;
import net.minecraft.util.text.translation.LanguageMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LanguageMap.class)
public abstract class MixinEntityNameLanguage {
    @Inject(method = "replaceWith", at = @At("RETURN"))
    private static void actinium$invalidateReplacedNames(CallbackInfo ci) {
        EntityNames.invalidateTranslations();
    }

    @Inject(method = "inject(Lnet/minecraft/util/text/translation/LanguageMap;Ljava/io/InputStream;)V",
        at = @At("RETURN"), remap = false)
    private static void actinium$invalidateInjectedNames(CallbackInfo ci) {
        EntityNames.invalidateTranslations();
    }
}
