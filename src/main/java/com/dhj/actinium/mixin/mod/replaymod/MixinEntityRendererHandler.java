package com.dhj.actinium.mixin.mod.replaymod;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

@Pseudo
@Mixin(targets = "com.replaymod.render.hooks.EntityRendererHandler", remap = false)
public abstract class MixinEntityRendererHandler {
    @Shadow public boolean omnidirectional;
    @Shadow @Final private long startTime;

    @WrapMethod(method = "renderWorld(FJ)V")
    private void actinium$renderCaptureView(float partialTicks, long finishTime, Operation<Void> original) {
        ReplayCapture.renderWorld(omnidirectional, startTime, partialTicks, finishTime, original);
    }
}
