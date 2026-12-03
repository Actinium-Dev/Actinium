package com.dhj.actinium.mixin.resourcepack;

import com.dhj.actinium.resourcepack.ctm.CtmModelRead;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonElement;
import net.minecraft.client.renderer.block.model.ModelBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Type;

@Mixin(targets = "net.minecraft.client.renderer.block.model.ModelBlock$Deserializer")
abstract class MixinCtmModelDeserializer {
    @Inject(method = "deserialize(Lcom/google/gson/JsonElement;Ljava/lang/reflect/Type;Lcom/google/gson/JsonDeserializationContext;)Lnet/minecraft/client/renderer/block/model/ModelBlock;",
            at = @At("RETURN"), remap = false)
    private void actinium$captureModelJson(JsonElement json, Type type, JsonDeserializationContext context,
                                           CallbackInfoReturnable<ModelBlock> cir) {
        CtmModelRead.deserialized(cir.getReturnValue(), json.getAsJsonObject());
    }
}
