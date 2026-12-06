package com.dhj.actinium.debug;

import net.coderbot.iris.debug.IrisGlDebug;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;

/** Owns diagnostic state outside transformed Minecraft classes. */
public final class MinecraftFrameDiagnostics {
    private long frameOutputToken;
    private long frameRenderToken;
    private long frameRenderCpuToken;
    private long frameOutputCpuToken;
    private long gameLoopStart;
    private long runTickStart;
    private long gameRendererStart;
    private long frameOutputStart;
    private long streamIndicatorStart;
    private long updateDisplayStart;
    private long scheduledTasksStart;
    private long preRenderGlErrorStart;
    private long soundListenerStart;
    private long renderSetupStart;
    private long fmlRenderTickStartStart;
    private long toastStart;
    private long fmlRenderTickEndStart;
    private long debugInfoStart;
    private long postRenderGlErrorStart;
    private long pauseStateStart;
    private long frameTimerStart;

    public void startGameLoopTiming() {
        this.gameLoopStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishGameLoopTiming() {
        IrisGlDebug.recordGameLoopStageTiming("total", this.gameLoopStart);
        IrisGlDebug.incrementGameLoopFrameCount();
    }

    public void startRunTickTiming() {
        this.runTickStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishRunTickTiming() {
        IrisGlDebug.recordGameLoopStageTiming("run-tick", this.runTickStart);
    }

    public void startScheduledTasksTiming() {
        this.scheduledTasksStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishScheduledTasksAndStartPreRenderGlErrorTiming() {
        IrisGlDebug.recordGameLoopStageTiming("scheduled-tasks", this.scheduledTasksStart);
        this.preRenderGlErrorStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishPreRenderGlErrorAndStartSoundTiming() {
        IrisGlDebug.recordGameLoopStageTiming("pre-render-gl-error", this.preRenderGlErrorStart);
        this.soundListenerStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishSoundAndStartRenderSetupTiming() {
        IrisGlDebug.recordGameLoopStageTiming("sound-listener", this.soundListenerStart);
        this.renderSetupStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishRenderSetupAndStartFmlRenderTickStartTiming() {
        IrisGlDebug.recordGameLoopStageTiming("render-setup", this.renderSetupStart);
        this.fmlRenderTickStartStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public boolean markGlErrorCheck(String message) {
        IrisGlDebug.markStage("minecraft:check-gl-error:" + message);
        if ("Pre render".equals(message) && !IrisGlDebug.shouldCheckPreRenderGlErrors()) {
            return true;
        } else if ("Post render".equals(message) && !IrisGlDebug.shouldCheckPostRenderGlErrors()) {
            return true;
        }
        return false;
    }

    public void startFrameRenderTimer() {
        IrisGlDebug.recordGameLoopStageTiming("fml-render-tick-start", this.fmlRenderTickStartStart);
        this.gameRendererStart = IrisGlDebug.beginGameLoopStageTiming();
        this.frameRenderToken = GpuTimings.begin(GpuStage.FRAME_RENDER);
        this.frameRenderCpuToken = RenderProfiling.beginCpu(ProfilePoint.FRAME_RENDER);
    }

    public void finishFrameRenderTimer() {
        RenderProfiling.endCpu(this.frameRenderCpuToken);
        this.frameRenderCpuToken = 0;
        GpuTimings.end(this.frameRenderToken);
        this.frameRenderToken = 0;
        IrisGlDebug.recordGameLoopStageTiming("game-renderer", this.gameRendererStart);
    }

    public void checkAfterGameRenderer() {
        IrisGlDebug.logWhiteScreenProbe("after-game-renderer");
        IrisGlDebug.check("minecraft:after-game-renderer");
    }

    public void startToastTiming() {
        this.toastStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishToastTiming() {
        IrisGlDebug.recordGameLoopStageTiming("toast", this.toastStart);
    }

    public void startFmlRenderTickEndTiming() {
        this.fmlRenderTickEndStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishFmlRenderTickEndTiming() {
        IrisGlDebug.recordGameLoopStageTiming("fml-render-tick-end", this.fmlRenderTickEndStart);
    }

    public void startDebugInfoTiming() {
        this.debugInfoStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishDebugInfoTiming() {
        IrisGlDebug.recordGameLoopStageTiming("debug-info", this.debugInfoStart);
    }

    public void probeAfterMainFramebufferBind() {
        IrisGlDebug.logWhiteScreenProbe("after-main-fbo-bind");
    }

    public void startFrameOutputTimer() {
        this.frameOutputStart = IrisGlDebug.beginGameLoopStageTiming();
        this.frameOutputToken = GpuTimings.begin(GpuStage.FRAME_OUTPUT);
        this.frameOutputCpuToken = RenderProfiling.beginCpu(ProfilePoint.FRAME_OUTPUT);
    }

    public void finishFrameOutputTimer() {
        RenderProfiling.endCpu(this.frameOutputCpuToken);
        this.frameOutputCpuToken = 0;
        GpuTimings.end(this.frameOutputToken);
        this.frameOutputToken = 0;
        IrisGlDebug.recordGameLoopStageTiming("framebuffer-output", this.frameOutputStart);
    }

    public void checkAfterFramebufferRender() {
        IrisGlDebug.logWhiteScreenProbe("after-framebuffer-render");
        IrisGlDebug.markStage("minecraft:after-framebuffer-render");
    }

    public void startStreamIndicatorTiming() {
        this.streamIndicatorStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void checkAfterStreamIndicator() {
        IrisGlDebug.recordGameLoopStageTiming("stream-indicator", this.streamIndicatorStart);
        IrisGlDebug.markStage("minecraft:after-stream-indicator");
    }

    public void markBeforeUpdateDisplay() {
        this.updateDisplayStart = IrisGlDebug.beginGameLoopStageTiming();
        IrisGlDebug.markStage("minecraft:before-update-display");
    }

    public void checkAfterUpdateDisplay() {
        IrisGlDebug.recordGameLoopStageTiming("update-display", this.updateDisplayStart);
        IrisGlDebug.markStage("minecraft:after-update-display");
        IrisGlDebug.logWhiteScreenProbe("after-update-display");
    }

    public void startPostRenderGlErrorTiming() {
        this.postRenderGlErrorStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishPostRenderGlErrorAndStartPauseStateTiming() {
        IrisGlDebug.recordGameLoopStageTiming("post-render-gl-error", this.postRenderGlErrorStart);
        this.pauseStateStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishPauseStateAndStartFrameTimerTiming() {
        IrisGlDebug.recordGameLoopStageTiming("pause-state", this.pauseStateStart);
        this.frameTimerStart = IrisGlDebug.beginGameLoopStageTiming();
    }

    public void finishFrameTimerTiming() {
        IrisGlDebug.recordGameLoopStageTiming("frame-timer", this.frameTimerStart);
    }
}
