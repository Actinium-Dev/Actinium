package com.dhj.actinium.mixin.vintage.core.startup;

import com.dhj.actinium.resourcepack.ResourcePackReload;
import java.util.List;
import java.util.Map;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.Locale;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Locale.class)
public abstract class MixinPackLocale {
    @Shadow Map<String, String> properties;

    @Inject(method = "loadLocaleDataFiles", at = @At("RETURN"))
    private void actinium$loadPackLanguages(IResourceManager manager, List<String> languages, CallbackInfo ci) {
        ResourcePackReload.loadPackLanguages(manager, languages, properties);
    }
}
