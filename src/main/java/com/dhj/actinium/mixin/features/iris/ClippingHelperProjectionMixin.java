package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.world.WorldFrameHistory;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.culling.ClippingHelperImpl;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ClippingHelperImpl.class)
public abstract class ClippingHelperProjectionMixin {
    @WrapMethod(method = "init()V")
    private void actinium$captureStableFrustum(Operation<Void> original) {
        WorldFrameHistory.captureFrustum(original::call);
    }
}
