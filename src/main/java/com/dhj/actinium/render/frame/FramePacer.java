package com.dhj.actinium.render.frame;

import com.dhj.actinium.render.world.WorldRenderFrames;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend.GateSample;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.mitchej123.lwjgl.LWJGLServiceProvider;
import dhj.embeddedt.embeddium.impl.render.frame.RenderAheadManager;
import net.coderbot.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.Logger;

import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Coordinates real and generated swaps using the window's refresh period and measured driver waits. */
public final class FramePacer {

    interface Backend {
        VSyncMode effectiveVSyncMode();
        long refreshPeriodNanos();
        boolean vsyncHonored();
        int displayGeneration();
        void awaitPresent();
        void readGateSample(GateSample out);
        void pumpDisplayMessages();
        void parkNanos(long nanos);
        long nanoTime();
    }

    private static final class RenderBackendAdapter implements Backend {
        @Override public VSyncMode effectiveVSyncMode() { return RENDER_BACKEND.getEffectiveVSyncMode(); }
        @Override public long refreshPeriodNanos() { return RENDER_BACKEND.refreshPeriodNanos(); }
        @Override public boolean vsyncHonored() { return RENDER_BACKEND.vsyncHonored(); }
        @Override public int displayGeneration() { return RENDER_BACKEND.displayGeneration(); }
        @Override public void awaitPresent() { RENDER_BACKEND.awaitPresent(); }
        @Override public void readGateSample(GateSample out) { RENDER_BACKEND.readGateSample(out); }
        @Override public void pumpDisplayMessages() { GLStateManager.pumpDisplayMessages(); }
        @Override public void parkNanos(long nanos) { RENDER_BACKEND.parkNanos(nanos); }
        @Override public long nanoTime() { return System.nanoTime(); }
    }

    private static final FramePacer INSTANCE = new FramePacer(new RenderBackendAdapter(), ActiniumRuntime.logger());

    private final Backend backend;
    private final Logger logger;
    private final PacerSleeper sleeper;
    final PacerCore core;
    private final GateSample sample = new GateSample();
    private final Runnable pumpMessages;

    private boolean warnedUncapped;
    private int lastDisplayGeneration;

    private VSyncMode currentMode = VSyncMode.ON;
    // -1 ensures the first frame with an unknown refresh rate is logged.
    private int currentRefreshHz = -1;
    private int currentCapHz;
    private int currentEffectiveCapHz;

    FramePacer(Backend backend, Logger logger) {
        this.backend = backend;
        this.logger = logger;
        this.sleeper = new PacerSleeper(backend::nanoTime, backend::parkNanos, true);
        this.core = new PacerCore(backend::nanoTime, sleeper);
        this.pumpMessages = backend::pumpDisplayMessages;
    }

    public static void setIdleWork(LongConsumer work) {
        INSTANCE.core.setIdleWork(work);
    }

    public static void invalidate() {
        INSTANCE.core.invalidate();
    }

    public static boolean pacedLastFrame() {
        return INSTANCE.core.paced();
    }

    public static void beginStats() {
        INSTANCE.sleeper.resetStats();
    }

    public static String endStats() {
        final String summary = INSTANCE.sleeper.summary(INSTANCE.configLine());
        INSTANCE.logger.info(summary);
        return summary;
    }

    private static String configLine(VSyncMode mode, int refreshHz, int capHz, int ceilingHz) {
        return "cfg=[" + mode + " refresh=" + refreshHz + "Hz cap=" + capHz + " ceiling=" + ceilingHz + "Hz]";
    }

    private String configLine() {
        return configLine(currentMode, currentRefreshHz, currentCapHz, currentEffectiveCapHz);
    }

    /** Select the mode at submission, with a current context and the world that was just rendered. */
    public static void recordRenderAhead(Minecraft minecraft, RenderAheadManager queue) {
        final boolean supported = LWJGLServiceProvider.LWJGL.isOpenGLVersionSupported(3, 2);
        final int limit = supported ? ActiniumRuntime.options().advanced.cpuRenderAheadLimit : 0;
        final boolean shaderWorld = supported && limit == 0 && minecraft.world != null
                && RENDER_BACKEND.isOpenGL() && Iris.enabled && IrisApi.getInstance().isShaderPackInUse();
        queue.endFrame(WorldRenderFrames.renderAheadLimit(limit, shaderWorld), shaderWorld);
    }

    /**
     * Closes the previous frame and prepares the next one. Returns the interval between the last two presentations,
     * which the HUD chart uses as the measured frame time.
     */
    public static long endFrame(int capHz, Runnable renderAheadWait) {
        return INSTANCE.advanceFrame(capHz, renderAheadWait);
    }

    long advanceFrame(int capHz, Runnable renderAheadWait) {
        final VSyncMode mode = backend.effectiveVSyncMode();
        final int cap = Math.max(capHz, 0);
        final long refreshPeriodNanos = backend.refreshPeriodNanos();
        final boolean honored = backend.vsyncHonored();
        final int refreshHz = refreshHz(mode, cap, refreshPeriodNanos);

        core.setRefreshPeriodNanos(refreshPeriodNanos);
        core.setFifo(mode == VSyncMode.ON);
        core.setVsyncOn(mode == VSyncMode.ON && honored);
        core.setCap(cap);

        final int generation = backend.displayGeneration();
        if (generation != lastDisplayGeneration) {
            lastDisplayGeneration = generation;
            core.invalidate();
        }

        if (mode == VSyncMode.ON && honored) {
            backend.awaitPresent();
        }
        backend.readGateSample(sample);
        core.onGateSample(sample.durationNanos, sample.endNanos);
        core.onGpuWait(sample.gpuWaitNanos);

        core.beginFrame(renderAheadWait, pumpMessages);
        noteConfig(mode, refreshHz, cap, core.effectiveCapHz());

        return core.lastPresentIntervalNanos();
    }

    /** Swaps a generated image without polling events or advancing the real-frame clock. */
    public static void swapGenerated(int index, int count) {
        INSTANCE.core.presentGenerated(index, count, GLStateManager::swapBuffers);
    }

    /** Includes a second display backend in the real frame's pacing budget. */
    public static boolean swapGenerated(int index, int count, BooleanSupplier swap) {
        return INSTANCE.core.tryPresentGenerated(index, count, swap);
    }

    /** Reserves the last presentation slot for Minecraft's real image. */
    public static void beforePresent() {
        INSTANCE.core.beforePresent(INSTANCE.backend.nanoTime(), GLSMFramebuffer.takeFirstClearBlockNanos());
    }

    private void noteConfig(VSyncMode mode, int refreshHz, int capHz, int effectiveCapHz) {
        if (mode == currentMode && refreshHz == currentRefreshHz && capHz == currentCapHz
            && effectiveCapHz == currentEffectiveCapHz) {
            return;
        }

        currentMode = mode;
        currentRefreshHz = refreshHz;
        currentCapHz = capHz;
        currentEffectiveCapHz = effectiveCapHz;

        logger.info(pacingLine(mode, refreshHz, capHz, effectiveCapHz));
    }

    static String pacingLine(VSyncMode mode, int refreshHz, int capHz, int effectiveCapHz) {
        final StringBuilder sb = new StringBuilder("Frame pacing: ");
        sb.append(switch (mode) {
            case OFF -> "vsync off";
            case MAILBOX -> "mailbox";
            case ON -> "vsync";
        });
        if (mode.tearFree() && refreshHz > 0) sb.append(' ').append(refreshHz).append("Hz");
        if (mode.tearFree() && refreshHz <= 0) {
            sb.append(", refresh rate unknown");
        }
        if (capHz > 0) {
            sb.append(", cap ").append(capHz);
            if (effectiveCapHz > 0 && effectiveCapHz != capHz) sb.append(" -> ").append(effectiveCapHz);
        }
        return sb.toString();
    }

    private int refreshHz(VSyncMode mode, int capHz, long refreshPeriodNanos) {
        final int hz = RenderBackend.hzFromPeriod(refreshPeriodNanos);
        if (hz == 0 && capHz == 0 && mode == VSyncMode.ON && !warnedUncapped) {
            warnedUncapped = true;
            logger.warn("Display refresh rate is unknown, so the frame rate cannot be bounded if the driver ignores vsync. Set Max Framerate to bound it.");
        }
        return hz;
    }

    static String debugIndicator(VSyncMode mode, int refreshHz, int capHz, int effectiveCapHz, boolean locked, boolean probing) {
        final int cap = Math.max(capHz, 0);
        final boolean showCap = cap > 0;
        if (!mode.tearFree() && !showCap) return null;

        final StringBuilder sb = new StringBuilder(" [");
        if (mode.tearFree()) {
            sb.append(mode == VSyncMode.MAILBOX ? "mailbox" : "vsync");
            if (refreshHz > 0) sb.append(' ').append(refreshHz);
            if (mode == VSyncMode.ON) {
                if (probing) sb.append(", probing");
                else if (!locked) sb.append(", wall clock");
            }
            if (showCap) sb.append(", cap ").append(cap).append(" -> ").append(effectiveCapHz);
        } else {
            sb.append("cap ").append(cap);
        }
        return sb.append(']').toString();
    }

    public static long gateDurationNanos() { return INSTANCE.sample.durationNanos; }

    public static long gpuWaitNanos() { return INSTANCE.core.lastGpuWaitNanos(); }

    public static long slackNanos() { return INSTANCE.core.slackNanos(); }

    public static long spinNanos() { return INSTANCE.sleeper.lastFrameSpinNanos; }

    public static long marginNanos() { return INSTANCE.core.marginNanos(); }

    public static long presentIntervalNanos() { return INSTANCE.core.lastPresentIntervalNanos(); }

    public static long idleOvershootNanos() { return INSTANCE.core.lastIdleOvershootNanos(); }

    public static int effectiveCapHz() { return INSTANCE.core.effectiveCapHz(); }

    public static boolean locked() { return INSTANCE.core.locked(); }

    public static boolean probing() { return INSTANCE.core.probing(); }

    public static String debugIndicator() {
        return debugIndicator(INSTANCE.currentMode, INSTANCE.currentRefreshHz, INSTANCE.currentCapHz,
                INSTANCE.currentEffectiveCapHz, locked(), probing());
    }
}
