package com.dhj.actinium.mixin.features.iris;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.shader.Framebuffer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.dhj.actinium.debug.DebuggerExtensionImpl;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftGlDebugMixin {
    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Ljava/util/Queue;isEmpty()Z")
    )
    private void actinium$startScheduledTasksTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startScheduledTasksTiming();
    }

    @Inject(method = "runGameLoop", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/profiler/Profiler;endSection()V", ordinal = 0))
    private void actinium$finishScheduledTasksTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishScheduledTasksTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;checkGLError(Ljava/lang/String;)V", ordinal = 0)
    )
    private void actinium$startPreRenderGlErrorTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startPreRenderGlErrorTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/audio/SoundHandler;setListener(Lnet/minecraft/entity/Entity;F)V")
    )
    private void actinium$finishPreRenderGlErrorAndStartSoundTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishPreRenderGlErrorAndStartSoundTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;pushMatrix()V", ordinal = 0)
    )
    private void actinium$finishSoundAndStartRenderSetupTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishSoundAndStartRenderSetupTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickStart(F)V", remap = false)
    )
    private void actinium$startFmlRenderTickStartTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startFmlRenderTickStartTiming();
    }

    @Inject(method = "runGameLoop", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/GlStateManager;enableTexture2D()V", shift = At.Shift.AFTER))
    private void actinium$finishRenderSetupTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishRenderSetupTiming();
    }

    @Inject(method = "runGameLoop", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickStart(F)V",
        shift = At.Shift.AFTER, remap = false))
    private void actinium$finishFmlRenderTickStartTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishFmlRenderTickStartTiming();
    }

    @Inject(method = "checkGLError(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void actinium$markGlErrorCheck(String message, CallbackInfo ci) {
        if (DebuggerExtensionImpl.frameDiagnostics().markGlErrorCheck(message)) {
            ci.cancel();
        }
    }

    @WrapOperation(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V")
    )
    private void actinium$timeFrameRender(EntityRenderer renderer, float partialTicks, long finishTimeNano, Operation<Void> original) {
        DebuggerExtensionImpl.frameDiagnostics().startFrameRenderTimer();
        try {
            original.call(renderer, partialTicks, finishTimeNano);
        } finally {
            DebuggerExtensionImpl.frameDiagnostics().finishFrameRenderTimer();
        }
        DebuggerExtensionImpl.frameDiagnostics().checkAfterGameRenderer();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/toasts/GuiToast;drawToast(Lnet/minecraft/client/gui/ScaledResolution;)V")
    )
    private void actinium$startToastTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startToastTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/toasts/GuiToast;drawToast(Lnet/minecraft/client/gui/ScaledResolution;)V", shift = At.Shift.AFTER)
    )
    private void actinium$finishToastTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishToastTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickEnd(F)V", remap = false)
    )
    private void actinium$startFmlRenderTickEndTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startFmlRenderTickEndTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickEnd(F)V", shift = At.Shift.AFTER, remap = false)
    )
    private void actinium$finishFmlRenderTickEndTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishFmlRenderTickEndTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;displayDebugInfo(J)V")
    )
    private void actinium$startDebugInfoTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startDebugInfoTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;displayDebugInfo(J)V", shift = At.Shift.AFTER)
    )
    private void actinium$finishDebugInfoTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishDebugInfoTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/shader/Framebuffer;bindFramebuffer(Z)V", shift = At.Shift.AFTER)
    )
    private void actinium$probeAfterMainFramebufferBind(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().probeAfterMainFramebufferBind();
    }

    @WrapOperation(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/shader/Framebuffer;framebufferRender(II)V")
    )
    private void actinium$timeFrameOutput(Framebuffer framebuffer, int width, int height, Operation<Void> original) {
        DebuggerExtensionImpl.frameDiagnostics().startFrameOutputTimer();
        try {
            original.call(framebuffer, width, height);
        } finally {
            DebuggerExtensionImpl.frameDiagnostics().finishFrameOutputTimer();
        }
        DebuggerExtensionImpl.frameDiagnostics().checkAfterFramebufferRender();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;renderStreamIndicator(F)V")
    )
    private void actinium$startStreamIndicatorTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startStreamIndicatorTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;renderStreamIndicator(F)V", shift = At.Shift.AFTER)
    )
    private void actinium$checkAfterStreamIndicator(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().checkAfterStreamIndicator();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V")
    )
    private void actinium$markBeforeUpdateDisplay(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().markBeforeUpdateDisplay();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V", shift = At.Shift.AFTER)
    )
    private void actinium$checkAfterUpdateDisplay(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().checkAfterUpdateDisplay();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Ljava/lang/Thread;yield()V", shift = At.Shift.AFTER)
    )
    private void actinium$startPostRenderGlErrorTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().startPostRenderGlErrorTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;fpsCounter:I", ordinal = 0)
    )
    private void actinium$finishPostRenderGlErrorAndStartPauseStateTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishPostRenderGlErrorAndStartPauseStateTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;frameTimer:Lnet/minecraft/util/FrameTimer;", ordinal = 0)
    )
    private void actinium$finishPauseStateAndStartFrameTimerTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishPauseStateAndStartFrameTimerTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;startNanoTime:J", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER)
    )
    private void actinium$finishFrameTimerTiming(CallbackInfo ci) {
        DebuggerExtensionImpl.frameDiagnostics().finishFrameTimerTiming();
    }
}
