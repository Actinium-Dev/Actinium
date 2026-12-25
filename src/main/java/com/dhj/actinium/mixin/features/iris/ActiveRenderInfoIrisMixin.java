package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.world.WorldFrameHistory;
import net.minecraft.client.renderer.ActiveRenderInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

@Mixin(ActiveRenderInfo.class)
public class ActiveRenderInfoIrisMixin {
    @Shadow
    private static FloatBuffer MODELVIEW;

    @Shadow
    private static FloatBuffer PROJECTION;

    @Inject(method = "updateRenderInfo(Lnet/minecraft/entity/Entity;Z)V", at = @At("TAIL"))
    private static void actinium$captureRenderMatrices(CallbackInfo ci) {
        WorldFrameHistory.captureActiveRenderInfo(PROJECTION, MODELVIEW);
    }
}
