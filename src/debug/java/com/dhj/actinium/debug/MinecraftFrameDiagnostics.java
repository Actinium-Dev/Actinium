package com.dhj.actinium.debug;

import net.coderbot.iris.debug.IrisGlDebug;
import dhj.embeddedt.embeddium.impl.gl.profiling.TimerQueryManager;

/** Owns diagnostic state outside transformed Minecraft classes. */
public final class MinecraftFrameDiagnostics {
    private TimerQueryManager frameOutputTimer;
    private TimerQueryManager frameRenderTimer;
    private long frameOutputCpuStart;
    private long frameRenderCpuStart;
    private boolean frameOutputProfiling;
    private boolean frameRenderProfiling;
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
        if (!IrisGlDebug.shouldCaptureGpuPerfTiming()) {
            this.frameRenderProfiling = false;
            return;
        }

        if (this.frameRenderTimer == null) {
            this.frameRenderTimer = new TimerQueryManager();
        }

        this.frameRenderTimer.updateTime();
        this.frameRenderCpuStart = System.nanoTime();
        this.frameRenderProfiling = true;
        this.frameRenderTimer.startProfiling();
    }

    public void checkAfterGameRenderer() {
        if (this.frameRenderProfiling) {
            this.frameRenderTimer.finishProfiling();
            IrisGlDebug.logFrameRenderTiming(System.nanoTime() - this.frameRenderCpuStart, this.frameRenderTimer.getLastTime());
            this.frameRenderProfiling = false;
        }
        IrisGlDebug.recordGameLoopStageTiming("game-renderer", this.gameRendererStart);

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
        if (!IrisGlDebug.shouldCaptureGpuPerfTiming()) {
            this.frameOutputProfiling = false;
            return;
        }

        if (this.frameOutputTimer == null) {
            this.frameOutputTimer = new TimerQueryManager();
        }

        this.frameOutputTimer.updateTime();
        this.frameOutputCpuStart = System.nanoTime();
        this.frameOutputProfiling = true;
        this.frameOutputTimer.startProfiling();
    }

    public void checkAfterFramebufferRender() {
        if (this.frameOutputProfiling) {
            this.frameOutputTimer.finishProfiling();
            IrisGlDebug.logFrameOutputTiming(System.nanoTime() - this.frameOutputCpuStart, this.frameOutputTimer.getLastTime());
            this.frameOutputProfiling = false;
        }
        IrisGlDebug.recordGameLoopStageTiming("framebuffer-output", this.frameOutputStart);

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
