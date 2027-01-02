package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.gui.ActiniumWindowModeController;
import com.dhj.actinium.hud.runtime.PerformanceIndicators;
import com.dhj.actinium.render.BufferBuilderStreamingDrawer;
import com.dhj.actinium.render.EndPortalCompositeRenderer;
import com.dhj.actinium.render.fps.FpsReducer;
import com.dhj.actinium.render.fps.GuiWorldFrames;
import com.dhj.actinium.render.frame.FramePacer;
import com.dhj.actinium.render.iris.WorldRenderRecovery;
import com.dhj.actinium.render.world.WorldRenderFrames;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.startup.SdlFrameLifecycle;
import com.dhj.actinium.startup.SdlGpuBootstrap;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.DisplaySwap;
import com.gtnewhorizons.angelica.glsm.GLSMTextureLifetime;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.gtnewhorizons.angelica.rendering.GlintClock;
import com.gtnewhorizons.angelica.rendering.ExtraWindow;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLightCache;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.render.frame.RenderAheadManager;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.dhj.actinium.debug.DebugEntrypoint;
import net.coderbot.iris.debug.IrisGlDebug;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import net.coderbot.iris.debug.flight.GlFlightStreamingSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public class MixinMinecraft {
    @Unique
    private final RenderAheadManager celeritas$renderAheadManager = new RenderAheadManager();

    @Inject(method = "runTick", at = @At("HEAD"))
    private void preRender(CallbackInfo ci) {
        ActiniumWindowModeController.synchronize((Minecraft) (Object) this);
    }

    @Inject(method = "toggleFullscreen", at = @At("HEAD"), cancellable = true)
    private void actinium$toggleFullscreenMode(CallbackInfo ci) {
        ActiniumWindowModeController.toggleFullscreen((Minecraft) (Object) this);
        ci.cancel();
    }

    @Inject(method = "checkWindowResize", at = @At("RETURN"))
    private void actinium$synchronizeDisplaySize(CallbackInfo ci) {
        // The frame pacer's extra event pump can publish a size whose resize flag is cleared by the next pump.
        ActiniumWindowModeController.synchronizeDisplaySize((Minecraft) (Object) this);
    }

    @Inject(method = "getLimitFramerate", at = @At("HEAD"), cancellable = true)
    private void actinium$useLoadingScreenFramerateLimit(CallbackInfoReturnable<Integer> cir) {
        Minecraft minecraft = (Minecraft) (Object) this;
        if (minecraft.world == null && minecraft.currentScreen != null) {
            cir.setReturnValue(ActiniumRuntime.options().performance.loadingScreenFramerateLimit);
        }
    }

    /** One shot, matching the upstream first-frame bootstrap: a list left open before the loop starts would swallow the next frame's records. */
    @Unique
    private boolean actinium$displayListsChecked;

    @Inject(method = "runGameLoop", at = @At("HEAD"))
    private void beginRenderFrame(CallbackInfo ci) {
        WorldRenderFrames.beginDisplayFrame();
        GuiWorldFrames.beginDisplayFrame();
        TesrLightCache.beginFrame();
        if (!actinium$displayListsChecked) {
            actinium$displayListsChecked = true;
            DisplayListManager.abortIfLeaked();
        }
        GlFlightRecording.beginFrame(RenderFrames.current());
        SdlFrameLifecycle.beginFrame();
        EndPortalCompositeRenderer.beginFrame();
        GlintClock.beginFrame(Minecraft.getSystemTime());
        if (AngelicaConfig.entityShadowReplayEnabled()) {
            EntityShadowReplay.beginFrame();
        }
    }

    @Inject(method = "runGameLoop", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V"))
    private void actinium$identifyDisplayTarget(CallbackInfo ci) {
        GuiWorldFrames.setDisplayTarget(((Minecraft) (Object) this).getFramebuffer());
    }

    @Inject(method = "runGameLoop", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/shader/Framebuffer;framebufferRender(II)V"))
    private void actinium$presentGeneratedFrames(CallbackInfo ci) {
        WorldRenderFrames.presentGenerated(((Minecraft) (Object) this).getFramebuffer());
    }

    @Inject(
            method = "runGameLoop",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Minecraft;updateDisplay()V",
                    shift = At.Shift.BEFORE
            )
    )
    private void endStreamingFrame(CallbackInfo ci) {
        GLSMTextureLifetime.onFrameEnd();
        ShaderManager.endFrame();
        FramePacer.recordRenderAhead((Minecraft) (Object) this, celeritas$renderAheadManager);
        GlFlightRecording.beginStreamingSync(GlFlightStreamingSource.TESSELLATOR);
        TessellatorStreamingDrawer.endFrame();
        GlFlightRecording.endStreamingSync(GlFlightStreamingSource.TESSELLATOR);
        GlFlightRecording.beginStreamingSync(GlFlightStreamingSource.BUFFER_BUILDER);
        BufferBuilderStreamingDrawer.endFrame();
        GlFlightRecording.endStreamingSync(GlFlightStreamingSource.BUFFER_BUILDER);
        TesrBatchRenderer.INSTANCE.endFrame();
        FramePacer.beforePresent();
        GLStateManager.allowPresentSkip();
        GlFlightRecording.beginSwap();
    }

    @Inject(method = "updateDisplay", at = @At("HEAD"))
    private void actinium$endBackendFrame(CallbackInfo ci) {
        SdlFrameLifecycle.endFrame();
    }

    @Inject(method = "updateDisplay", at = @At("RETURN"))
    private void actinium$beginBackendFrame(CallbackInfo ci) {
        SdlFrameLifecycle.beginFrame();
    }

    @Inject(
            method = "runGameLoop",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Minecraft;updateDisplay()V",
                    shift = At.Shift.AFTER
            )
    )
    private void actinium$finishDisplaySwap(CallbackInfo ci) {
        SdlGpuBootstrap.onFrameDisplayed();
        GlFlightRecording.endSwap();
        WorldRenderFrames.displayed();
        GuiWorldFrames.displayed();
    }

    @Inject(method = "loadWorld(Lnet/minecraft/client/multiplayer/WorldClient;Ljava/lang/String;)V", at = @At("HEAD"))
    private void actinium$discardWorldFrameOnWorldChange(WorldClient world, String loadingMessage, CallbackInfo ci) {
        if (((Minecraft) (Object) this).world != world) {
            try {
                WorldRenderFrames.worldChanged();
            } finally {
                GuiWorldFrames.discard();
            }
        }
    }

    @Inject(method = "shutdownMinecraftApplet", at = @At("HEAD"))
    private void actinium$releaseWorldFrame(CallbackInfo ci) {
        celeritas$renderAheadManager.clear();
        try {
            WorldRenderFrames.shutdown();
        } finally {
            try {
                GuiWorldFrames.discard();
            } finally {
                ExtraWindow.closeAll();
            }
        }
    }

    /**
     * Replaces the unconditional {@code Thread.yield()} that follows presentation. The pacer decides the next frame's
     * start time from the gate sample recorded around the swap, and calls the original yield only when it is not
     * pacing the frame itself.
     */
    @WrapOperation(
            method = "runGameLoop",
            at = @At(value = "INVOKE", target = "Ljava/lang/Thread;yield()V", remap = false)
    )
    private void actinium$paceFrame(Operation<Void> original) {
        long token = RenderProfiling.beginCpu(ProfilePoint.FRAME_LIMIT);
        try {
            final Minecraft minecraft = (Minecraft) (Object) this;
            FpsReducer.evaluateFrame();
            final int userCap = minecraft.isFramerateLimitBelowMax() ? minecraft.getLimitFramerate() : 0;
            final int capHz = FpsReducer.effectiveCap(userCap, minecraft.world == null && minecraft.currentScreen != null);
            FramePacer.endFrame(capHz, celeritas$renderAheadManager.pendingWait());
            if (!FramePacer.pacedLastFrame()) {
                original.call();
            }
        } finally {
            RenderProfiling.endCpu(token);
        }
    }

    /**
     * Drops the vanilla frame limiter. lwjglx implements it as a one-millisecond sleep followed by a yield loop, which
     * stacks on top of the driver's vblank wait and adds jitter instead of bounding the frame rate.
     */
    @WrapOperation(
            method = "runGameLoop",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/Display;sync(I)V", remap = false)
    )
    private void actinium$skipVanillaFpsLimit(int fps, Operation<Void> original) {
    }

    @WrapMethod(method = "runGameLoop")
    private void actinium$recordRenderFrame(Operation<Void> original) {
        final int modelViewDepth = WorldRenderRecovery.modelViewDepth();
        RenderFrames.begin();
        long cpuToken = 0;
        boolean successful = false;
        try {
            DebugEntrypoint.beginFrame();
            cpuToken = RenderProfiling.beginCpu(ProfilePoint.FRAME);
            original.call();
            successful = true;
        } catch (Throwable failure) {
            WorldRenderRecovery.restoreFrameModelView(modelViewDepth, failure);
            throw failure;
        } finally {
            try {
                try {
                    DebugEntrypoint.endFrame(successful);
                } finally {
                    RenderProfiling.endCpu(cpuToken);
                }
                RenderProfiling.poll(false);
                GpuTimings.poll();
            } finally {
                try {
                    GlFlightRecording.endFrame();
                } finally {
                    if (!successful) WorldRenderFrames.skip();
                    GuiWorldFrames.setDisplayTarget(null);
                    RenderFrames.end();
                }
            }
        }
    }

    @Inject(method = "shutdownMinecraftApplet",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/Display;destroy()V", remap = false))
    private void actinium$closeFlightRecorder(CallbackInfo ci) {
        DebugEntrypoint.shutdown();
    }

    @WrapMethod(method = "runTick")
    private void actinium$profileTick(Operation<Void> original) {
        long token = RenderProfiling.beginCpu(ProfilePoint.TICK);
        try {
            original.call();
        } finally {
            RenderProfiling.endCpu(token);
        }
    }

    @WrapOperation(method = "runGameLoop",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V"))
    private void actinium$profilePresentation(Minecraft minecraft, Operation<Void> original) {
        long token = RenderProfiling.beginCpu(ProfilePoint.PRESENT);
        boolean armed = WorldRenderFrames.armDisplaySwap();
        try {
            original.call(minecraft);
        } finally {
            if (armed) DisplaySwap.cancel();
            RenderProfiling.endCpu(token);
        }
    }

    @Inject(method = "shutdownMinecraftApplet", at = @At("RETURN"))
    private void actinium$shutdownGpuCulling(CallbackInfo ci) {
        GpuCulling.shutdown();
    }

    @Inject(method = "shutdownMinecraftApplet", at = @At("RETURN"))
    private void actinium$shutdownPerformanceIndicator(CallbackInfo ci) {
        PerformanceIndicators.shutdown();
    }
}
