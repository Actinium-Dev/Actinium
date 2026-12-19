package com.dhj.actinium.mixin.mod.replaymod;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.replaymod.render.blend.BlendState", remap = false)
public abstract class MixinBlendState {
    @Inject(method = "setState(Lcom/replaymod/render/blend/BlendState;)V", at = @At("RETURN"))
    private static void actinium$trackBlendExport(@Coerce Object state, CallbackInfo ci) {
        ReplayCapture.setExportingBlend(state != null);
    }
}
