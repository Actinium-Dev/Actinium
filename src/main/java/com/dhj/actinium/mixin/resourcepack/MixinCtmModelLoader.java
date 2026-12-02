package com.dhj.actinium.mixin.resourcepack;

import com.dhj.actinium.resourcepack.ResourcePackReload;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.IModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraftforge.client.model.ModelLoader$VanillaLoader", remap = false)
public abstract class MixinCtmModelLoader {
    @Inject(method = "loadModel", at = @At("RETURN"), cancellable = true)
    private void actinium$applyModelMetadata(ResourceLocation location, CallbackInfoReturnable<IModel> cir) {
        cir.setReturnValue(ResourcePackReload.modelLoad(location, cir.getReturnValue()));
    }
}
