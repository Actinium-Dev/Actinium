package com.dhj.actinium.mixin.resourcepack;

import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.ctm.CtmModelRead;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.IModel;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = "net.minecraftforge.client.model.ModelLoader$VanillaLoader", remap = false)
public abstract class MixinCtmModelLoader {
    @WrapMethod(method = "loadModel")
    private IModel actinium$applyModelMetadata(ResourceLocation location, Operation<IModel> original) {
        return CtmModelRead.duringLoad(() -> ResourcePackReload.modelLoad(location, original.call(location)));
    }
}
