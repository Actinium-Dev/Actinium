package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.world.WorldFrameHistory;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class EntityRendererProjectionMixin {
    @WrapMethod(method = "renderWorldPass(IFJ)V")
    private void actinium$projectionScope(int pass, float partialTicks, long finishTimeNano, Operation<Void> original) {
        WorldFrameHistory.renderWorldPass(() -> original.call(pass, partialTicks, finishTimeNano));
    }

    @Inject(method = "renderWorldPass(IFJ)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/ActiveRenderInfo;updateRenderInfo(Lnet/minecraft/entity/Entity;Z)V",
        shift = At.Shift.AFTER))
    private void actinium$captureCamera(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        WorldFrameHistory.captureCamera(partialTicks);
    }

    @Inject(method = {"renderWorldPass(IFJ)V", "renderCloudsCheck(Lnet/minecraft/client/renderer/RenderGlobal;FIDDD)V"},
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/util/glu/Project;gluPerspective(FFFF)V",
            ordinal = 0, shift = At.Shift.AFTER), require = 2)
    private void actinium$jitterBackground(CallbackInfo ci) {
        WorldFrameHistory.applyBackgroundJitter();
    }

    @Inject(method = {"renderWorldPass(IFJ)V", "renderCloudsCheck(Lnet/minecraft/client/renderer/RenderGlobal;FIDDD)V"},
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/util/glu/Project;gluPerspective(FFFF)V",
            ordinal = 1, shift = At.Shift.AFTER), require = 2)
    private void actinium$restoreWorldProjection(CallbackInfo ci) {
        WorldFrameHistory.restoreWorldProjection();
    }

    @WrapOperation(method = "renderWorldPass(IFJ)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/client/ForgeHooksClient;dispatchRenderLast(Lnet/minecraft/client/renderer/RenderGlobal;F)V",
        remap = false))
    private void actinium$renderLastWithStableProjection(RenderGlobal renderer, float partialTicks, Operation<Void> original) {
        WorldFrameHistory.finishProjection();
        original.call(renderer, partialTicks);
    }
}
