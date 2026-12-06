package com.dhj.actinium.mixin.features.iris;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.shader.Framebuffer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.dhj.actinium.debug.MinecraftFrameDiagnostics;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftGlDebugMixin {
    @Unique
    private final MinecraftFrameDiagnostics actinium$diagnostics = new MinecraftFrameDiagnostics();

    @Inject(method = "runGameLoop", at = @At("HEAD"))
    private void actinium$startGameLoopTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startGameLoopTiming();
    }

    @Inject(method = "runGameLoop", at = @At("RETURN"))
    private void actinium$finishGameLoopTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishGameLoopTiming();
    }

    @Inject(method = "runTick()V", at = @At("HEAD"))
    private void actinium$startRunTickTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startRunTickTiming();
    }

    @Inject(method = "runTick()V", at = @At("RETURN"))
    private void actinium$finishRunTickTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishRunTickTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Ljava/util/Queue;isEmpty()Z")
    )
    private void actinium$startScheduledTasksTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startScheduledTasksTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;checkGLError(Ljava/lang/String;)V", ordinal = 0)
    )
    private void actinium$finishScheduledTasksAndStartPreRenderGlErrorTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishScheduledTasksAndStartPreRenderGlErrorTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/audio/SoundHandler;setListener(Lnet/minecraft/entity/Entity;F)V")
    )
    private void actinium$finishPreRenderGlErrorAndStartSoundTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishPreRenderGlErrorAndStartSoundTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;pushMatrix()V", ordinal = 0)
    )
    private void actinium$finishSoundAndStartRenderSetupTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishSoundAndStartRenderSetupTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickStart(F)V", remap = false)
    )
    private void actinium$finishRenderSetupAndStartFmlRenderTickStartTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishRenderSetupAndStartFmlRenderTickStartTiming();
    }

    @Inject(method = "checkGLError(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void actinium$markGlErrorCheck(String message, CallbackInfo ci) {
        if (this.actinium$diagnostics.markGlErrorCheck(message)) {
            ci.cancel();
        }
    }

    @WrapOperation(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V")
    )
    private void actinium$timeFrameRender(EntityRenderer renderer, float partialTicks, long finishTimeNano, Operation<Void> original) {
        this.actinium$diagnostics.startFrameRenderTimer();
        try {
            original.call(renderer, partialTicks, finishTimeNano);
        } finally {
            this.actinium$diagnostics.finishFrameRenderTimer();
        }
        this.actinium$diagnostics.checkAfterGameRenderer();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/toasts/GuiToast;drawToast(Lnet/minecraft/client/gui/ScaledResolution;)V")
    )
    private void actinium$startToastTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startToastTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/toasts/GuiToast;drawToast(Lnet/minecraft/client/gui/ScaledResolution;)V", shift = At.Shift.AFTER)
    )
    private void actinium$finishToastTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishToastTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickEnd(F)V", remap = false)
    )
    private void actinium$startFmlRenderTickEndTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startFmlRenderTickEndTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/FMLCommonHandler;onRenderTickEnd(F)V", shift = At.Shift.AFTER, remap = false)
    )
    private void actinium$finishFmlRenderTickEndTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishFmlRenderTickEndTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;displayDebugInfo(J)V")
    )
    private void actinium$startDebugInfoTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startDebugInfoTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;displayDebugInfo(J)V", shift = At.Shift.AFTER)
    )
    private void actinium$finishDebugInfoTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishDebugInfoTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/shader/Framebuffer;bindFramebuffer(Z)V", shift = At.Shift.AFTER)
    )
    private void actinium$probeAfterMainFramebufferBind(CallbackInfo ci) {
        this.actinium$diagnostics.probeAfterMainFramebufferBind();
    }

    @WrapOperation(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/shader/Framebuffer;framebufferRender(II)V")
    )
    private void actinium$timeFrameOutput(Framebuffer framebuffer, int width, int height, Operation<Void> original) {
        this.actinium$diagnostics.startFrameOutputTimer();
        try {
            original.call(framebuffer, width, height);
        } finally {
            this.actinium$diagnostics.finishFrameOutputTimer();
        }
        this.actinium$diagnostics.checkAfterFramebufferRender();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;renderStreamIndicator(F)V")
    )
    private void actinium$startStreamIndicatorTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startStreamIndicatorTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;renderStreamIndicator(F)V", shift = At.Shift.AFTER)
    )
    private void actinium$checkAfterStreamIndicator(CallbackInfo ci) {
        this.actinium$diagnostics.checkAfterStreamIndicator();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V")
    )
    private void actinium$markBeforeUpdateDisplay(CallbackInfo ci) {
        this.actinium$diagnostics.markBeforeUpdateDisplay();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V", shift = At.Shift.AFTER)
    )
    private void actinium$checkAfterUpdateDisplay(CallbackInfo ci) {
        this.actinium$diagnostics.checkAfterUpdateDisplay();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Ljava/lang/Thread;yield()V", shift = At.Shift.AFTER)
    )
    private void actinium$startPostRenderGlErrorTiming(CallbackInfo ci) {
        this.actinium$diagnostics.startPostRenderGlErrorTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;fpsCounter:I", ordinal = 0)
    )
    private void actinium$finishPostRenderGlErrorAndStartPauseStateTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishPostRenderGlErrorAndStartPauseStateTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;frameTimer:Lnet/minecraft/util/FrameTimer;", ordinal = 0)
    )
    private void actinium$finishPauseStateAndStartFrameTimerTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishPauseStateAndStartFrameTimerTiming();
    }

    @Inject(
        method = "runGameLoop",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;startNanoTime:J", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER)
    )
    private void actinium$finishFrameTimerTiming(CallbackInfo ci) {
        this.actinium$diagnostics.finishFrameTimerTiming();
    }
}
