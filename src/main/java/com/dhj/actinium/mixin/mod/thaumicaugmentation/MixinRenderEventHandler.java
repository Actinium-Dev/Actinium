package com.dhj.actinium.mixin.mod.thaumicaugmentation;

import com.dhj.actinium.compat.thaumicaugmentation.ShaderTiles;
import com.dhj.actinium.shadows.ShadowRenderingState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "thecodex6824.thaumicaugmentation.client.event.RenderEventHandler", remap = false)
public abstract class MixinRenderEventHandler {
    @Shadow
    public static void onRenderEntities(int pass) {
        throw new AssertionError("Missing Thaumic Augmentation shader tile renderer");
    }

    @Inject(method = "onRenderShaderTile", at = @At("HEAD"), cancellable = true)
    private static void actinium$queueShaderTiles(CallbackInfo ci) {
        if (!ShaderTiles.enqueue(ShadowRenderingState.areShadowsCurrentlyBeingRendered(),
                MixinRenderEventHandler::onRenderEntities)) {
            ci.cancel();
        }
    }
}
