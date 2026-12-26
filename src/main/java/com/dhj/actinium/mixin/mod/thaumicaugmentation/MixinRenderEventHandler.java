package com.dhj.actinium.mixin.mod.thaumicaugmentation;

import com.dhj.actinium.compat.thaumicaugmentation.ThaumicShaderTiles;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import thecodex6824.thaumicaugmentation.client.event.RenderEventHandler;
import thecodex6824.thaumicaugmentation.common.util.IShaderRenderingCallback;

import java.util.ArrayList;

@Mixin(value = RenderEventHandler.class, remap = false)
public abstract class MixinRenderEventHandler {
    @Shadow @Final private static ArrayList<ArrayList<IShaderRenderingCallback>> SHADER_RENDERS;
    @Shadow private static boolean renderShaders;

    @Inject(
        method = "onRenderShaderTile(Lthecodex6824/thaumicaugmentation/common/util/ShaderType;"
            + "Lthecodex6824/thaumicaugmentation/common/util/IShaderRenderingCallback;)V",
        at = @At("HEAD"), cancellable = true
    )
    private static void actinium$beforeShaderTile(CallbackInfo ci) {
        if (!ThaumicShaderTiles.beforeQueue(SHADER_RENDERS, () -> renderShaders = false)) {
            ci.cancel();
        }
    }
}
