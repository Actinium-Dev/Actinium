package com.dhj.actinium.render.frame;

import com.dhj.actinium.render.world.WorldRenderFrames;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.startup.SdlGpuBootstrap;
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
        @Override public void pumpDisplayMessages() {
            if (core.effectiveCapHz() == 0 && effectiveVSyncMode() == VSyncMode.OFF) {
                RENDER_BACKEND.pumpAfterPresent();
            } else {
                GLStateManager.pumpDisplayMessages();
            }
        }
        @Override public void parkNanos(long nanos) { RENDER_BACKEND.parkNanos(nanos); }
        @Override public long nanoTime() { return System.nanoTime(); }
    }

    private static final Logger LOGGER = ActiniumRuntime.logger();

    private static Backend BACKEND = new RenderBackendAdapter();

    private static void parkNanos(long nanos) {
        BACKEND.parkNanos(nanos);
    }

    private static long nanoTime() {
        return BACKEND.nanoTime();
    }

    private static PacerSleeper sleeper = new PacerSleeper(FramePacer::nanoTime, FramePacer::parkNanos, true);
    static PacerCore core = new PacerCore(FramePacer::nanoTime, sleeper);
    private static final GateSample sample = new GateSample();

    private static boolean warnedUncapped;
    private static int lastDisplayGeneration;

    private static VSyncMode currentMode = VSyncMode.ON;
    private static int currentRefreshHz;
    private static int currentCapHz;
    private static int currentEffectiveCapHz;

    private static VSyncMode loggedMode;
    private static int loggedRefreshHz;
    private static int loggedCapHz;
    private static int loggedEffectiveCapHz;
    private static boolean loggedLocked;
    private static boolean loggedProbing;

    private FramePacer() {}

    public static void setIdleWork(LongConsumer work) {
        core.setIdleWork(work);
    }

    public static void invalidate() {
        core.invalidate();
    }

    public static boolean pacedLastFrame() {
        return core.paced();
    }

    public static void beginStats() {
        sleeper.resetStats();
    }

    public static String endStats() {
        final String summary = sleeper.summary(configLine());
        LOGGER.info(summary);
        return summary;
    }

    private static String configLine(VSyncMode mode, int refreshHz, int capHz, int ceilingHz) {
        return "cfg=[" + mode + " refresh=" + refreshHz + "Hz cap=" + capHz + " ceiling=" + ceilingHz + "Hz]";
    }

    private static String configLine() {
        return configLine(currentMode, currentRefreshHz, currentCapHz, currentEffectiveCapHz);
    }

    /** Select the mode at submission, with a current context and the world that was just rendered. */
    public static void recordRenderAhead(Minecraft minecraft, RenderAheadManager queue) {
        final boolean supported = LWJGLServiceProvider.LWJGL.isOpenGLVersionSupported(3, 2);
        final int limit = supported ? ActiniumRuntime.options().advanced.cpuRenderAheadLimit : 0;
        final boolean shaderWorld = supported && limit == 0 && minecraft.world != null
                && !SdlGpuBootstrap.isActive() && Iris.enabled && IrisApi.getInstance().isShaderPackInUse();
        queue.endFrame(WorldRenderFrames.renderAheadLimit(limit, shaderWorld), shaderWorld);
    }

    /**
     * Closes the previous frame and prepares the next one. Returns the interval between the last two presentations,
     * which the HUD chart uses as the measured frame time.
     */
    public static long endFrame(int capHz, Runnable renderAheadWait) {
        final VSyncMode mode = BACKEND.effectiveVSyncMode();
        final int cap = Math.max(capHz, 0);
        final long refreshPeriodNanos = BACKEND.refreshPeriodNanos();
        final boolean honored = BACKEND.vsyncHonored();
        final int refreshHz = refreshHz(mode, cap, refreshPeriodNanos);

        core.setRefreshPeriodNanos(refreshPeriodNanos);
        core.setFifo(mode == VSyncMode.ON);
        core.setVsyncOn(mode == VSyncMode.ON && honored);
        core.setCap(cap);

        final int generation = BACKEND.displayGeneration();
        if (generation != lastDisplayGeneration) {
            lastDisplayGeneration = generation;
            core.invalidate();
        }

        if (mode == VSyncMode.ON && honored) {
            BACKEND.awaitPresent();
        }
        BACKEND.readGateSample(sample);
        core.onGateSample(sample.durationNanos, sample.endNanos);
        core.onGpuWait(sample.gpuWaitNanos);

        core.beginFrame(renderAheadWait, () -> BACKEND.pumpDisplayMessages());

        final int effectiveCapHz = core.effectiveCapHz();
        final boolean locked = core.locked();
        final boolean probing = core.probing();

        currentMode = mode;
        currentRefreshHz = refreshHz;
        currentCapHz = cap;
        currentEffectiveCapHz = effectiveCapHz;

        maybeLog(mode, refreshHz, cap, effectiveCapHz, locked, probing);

        return core.lastPresentIntervalNanos();
    }

    /** Swaps a generated image without polling events or advancing the real-frame clock. */
    public static void swapGenerated(int index, int count) {
        core.presentGenerated(index, count, GLStateManager::swapBuffers);
    }

    /** Includes a second display backend in the real frame's pacing budget. */
    public static boolean swapGenerated(int index, int count, BooleanSupplier swap) {
        return core.tryPresentGenerated(index, count, swap);
    }

    /** Reserves the last presentation slot for Minecraft's real image. */
    public static void beforePresent() {
        core.beforePresent(nanoTime(), GLSMFramebuffer.takeFirstClearBlockNanos());
    }

    private static void maybeLog(VSyncMode mode, int refreshHz, int capHz, int effectiveCapHz, boolean locked, boolean probing) {
        if (mode == loggedMode && refreshHz == loggedRefreshHz && capHz == loggedCapHz
            && effectiveCapHz == loggedEffectiveCapHz && locked == loggedLocked && probing == loggedProbing) {
            return;
        }
        loggedMode = mode;
        loggedRefreshHz = refreshHz;
        loggedCapHz = capHz;
        loggedEffectiveCapHz = effectiveCapHz;
        loggedLocked = locked;
        loggedProbing = probing;

        final String line = pacingLine(mode, refreshHz, capHz, effectiveCapHz, locked, probing);
        final boolean wallClock = mode == VSyncMode.ON && !locked && !probing;
        if (wallClock) LOGGER.warn(line);
        else LOGGER.info(line);
    }

    static String pacingLine(VSyncMode mode, int refreshHz, int capHz, int effectiveCapHz, boolean locked, boolean probing) {
        final StringBuilder sb = new StringBuilder("Frame pacing: ");
        sb.append(switch (mode) {
            case OFF -> "vsync off";
            case MAILBOX -> "mailbox";
            case ON -> "vsync";
        });
        if (mode.tearFree() && refreshHz > 0) sb.append(' ').append(refreshHz).append("Hz");
        if (mode == VSyncMode.ON) {
            if (locked) sb.append(", hardware paced");
            else if (probing) sb.append(", probing");
            else sb.append(", driver not blocking, paced by wall clock");
        }
        if (capHz > 0) {
            sb.append(", cap ").append(capHz);
            if (effectiveCapHz > 0 && effectiveCapHz != capHz) sb.append(" -> ").append(effectiveCapHz);
        }
        return sb.toString();
    }

    private static int refreshHz(VSyncMode mode, int capHz, long refreshPeriodNanos) {
        final int hz = RenderBackend.hzFromPeriod(refreshPeriodNanos);
        if (hz == 0 && capHz == 0 && mode == VSyncMode.ON && !warnedUncapped) {
            warnedUncapped = true;
            LOGGER.warn("Display refresh rate is unknown, so the frame rate cannot be bounded if the driver ignores vsync. Set Max Framerate to bound it.");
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

    public static long gateDurationNanos() { return sample.durationNanos; }

    public static long gpuWaitNanos() { return core.lastGpuWaitNanos(); }

    public static long slackNanos() { return core.slackNanos(); }

    public static long spinNanos() { return sleeper.lastFrameSpinNanos; }

    public static long marginNanos() { return core.marginNanos(); }

    public static long presentIntervalNanos() { return core.lastPresentIntervalNanos(); }

    public static long idleOvershootNanos() { return core.lastIdleOvershootNanos(); }

    public static int effectiveCapHz() { return core.effectiveCapHz(); }

    public static boolean locked() { return core.locked(); }

    public static boolean probing() { return core.probing(); }

    public static String debugIndicator() {
        return debugIndicator(currentMode, currentRefreshHz, currentCapHz, currentEffectiveCapHz, core.locked(), core.probing());
    }
}
