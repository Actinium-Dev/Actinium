package com.dhj.actinium.debug;

import net.coderbot.iris.debug.IrisGlDebug;
import com.gtnewhorizons.angelica.debugger.cpu.CpuStageRecorder;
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
    private final CpuStageRecorder stages;

    public MinecraftFrameDiagnostics(CpuStageRecorder stages) {
        this.stages = stages;
    }

    public void finishGameLoopTiming() {
        stages.finish();
    }

    public void finishScheduledTasksTiming() {
        stages.end("scheduled-tasks");
    }

    public void startScheduledTasksTiming() {
        stages.begin("scheduled-tasks");
    }

    public void startPreRenderGlErrorTiming() {
        stages.begin("pre-render-gl-error");
    }

    public void finishPreRenderGlErrorAndStartSoundTiming() {
        stages.end("pre-render-gl-error");
        stages.begin("sound-listener");
    }

    public void finishSoundAndStartRenderSetupTiming() {
        stages.end("sound-listener");
        stages.begin("render-setup");
    }

    public void finishRenderSetupTiming() {
        stages.end("render-setup");
    }

    public void startFmlRenderTickStartTiming() {
        stages.begin("fml-render-tick-start");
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
        this.frameRenderToken = GpuTimings.begin(GpuStage.FRAME_RENDER);
        this.frameRenderCpuToken = RenderProfiling.beginCpu(ProfilePoint.FRAME_RENDER);
    }

    public void finishFrameRenderTimer() {
        RenderProfiling.endCpu(this.frameRenderCpuToken);
        this.frameRenderCpuToken = 0;
        GpuTimings.end(this.frameRenderToken);
        this.frameRenderToken = 0;
    }

    public void checkAfterGameRenderer() {
        IrisGlDebug.logCurrentFramebufferSamples("after-game-renderer", 1);
        IrisGlDebug.check("minecraft:after-game-renderer");
    }

    public void startToastTiming() {
        stages.begin("toast");
    }

    public void finishFmlRenderTickStartTiming() {
        stages.end("fml-render-tick-start");
    }

    public void finishToastTiming() {
        stages.end("toast");
    }

    public void startFmlRenderTickEndTiming() {
        stages.begin("fml-render-tick-end");
    }

    public void finishFmlRenderTickEndTiming() {
        stages.end("fml-render-tick-end");
    }

    public void startDebugInfoTiming() {
        stages.begin("debug-info");
    }

    public void finishDebugInfoTiming() {
        stages.end("debug-info");
    }

    public void probeAfterMainFramebufferBind() {
        IrisGlDebug.logCurrentFramebufferSamples("after-main-fbo-bind", 1);
    }

    public void startFrameOutputTimer() {
        this.frameOutputToken = GpuTimings.begin(GpuStage.FRAME_OUTPUT);
        this.frameOutputCpuToken = RenderProfiling.beginCpu(ProfilePoint.FRAME_OUTPUT);
    }

    public void finishFrameOutputTimer() {
        RenderProfiling.endCpu(this.frameOutputCpuToken);
        this.frameOutputCpuToken = 0;
        GpuTimings.end(this.frameOutputToken);
        this.frameOutputToken = 0;
    }

    public void checkAfterFramebufferRender() {
        IrisGlDebug.logCurrentFramebufferSamples("after-framebuffer-render", 1);
        IrisGlDebug.markStage("minecraft:after-framebuffer-render");
    }

    public void startStreamIndicatorTiming() {
        stages.begin("stream-indicator");
    }

    public void checkAfterStreamIndicator() {
        stages.end("stream-indicator");
        IrisGlDebug.markStage("minecraft:after-stream-indicator");
    }

    public void markBeforeUpdateDisplay() {
        IrisGlDebug.markStage("minecraft:before-update-display");
    }

    public void checkAfterUpdateDisplay() {
        IrisGlDebug.markStage("minecraft:after-update-display");
        IrisGlDebug.logCurrentFramebufferSamples("after-update-display", 1);
    }

    public void startPostRenderGlErrorTiming() {
        stages.begin("post-render-gl-error");
    }

    public void finishPostRenderGlErrorAndStartPauseStateTiming() {
        stages.end("post-render-gl-error");
        stages.begin("pause-state");
    }

    public void finishPauseStateAndStartFrameTimerTiming() {
        stages.end("pause-state");
        stages.begin("frame-timer");
    }

    public void finishFrameTimerTiming() {
        stages.end("frame-timer");
    }
}
