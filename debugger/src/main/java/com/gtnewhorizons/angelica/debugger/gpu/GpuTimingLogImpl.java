package com.gtnewhorizons.angelica.debugger.gpu;

import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.RenderViewKind;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Aggregates each completed sample once while keeping original frame ranges and context ownership. */
public final class GpuTimingLogImpl implements GpuTimingSink {
    private static final Logger LOGGER = LogManager.getLogger("Actinium GPU timings");
    private final Map<Key, Window> windows = new LinkedHashMap<>();
    private long lastFlush = System.nanoTime();

    @Override
    public void accept(GpuTiming timing) {
        if (timing.outcome() != GpuTiming.Outcome.COMPLETED) {
            LOGGER.warn("GPU timing outcome={} frame={} view={}/{} stage={} detail={} context={} thread={}",
                timing.outcome(), timing.frameId(), timing.viewKind(), timing.viewId(), timing.stage(),
                timing.detail(), timing.contextGeneration(), timing.threadId());
            return;
        }
        Window window = windows.computeIfAbsent(new Key(timing.stage(), timing.detail(), timing.viewKind(), timing.contextGeneration()),
            ignored -> new Window());
        window.count++;
        window.firstFrame = Math.min(window.firstFrame, timing.frameId());
        window.lastFrame = Math.max(window.lastFrame, timing.frameId());
        window.total += timing.gpuNanos();
        window.maximum = Math.max(window.maximum, timing.gpuNanos());
        window.cpuTotal += timing.cpuEndNanos() - timing.cpuStartNanos();
    }

    @Override
    public void flush(boolean force) {
        long now = System.nanoTime();
        if (!force && now - lastFlush < 1_000_000_000L) return;
        windows.forEach((key, window) -> LOGGER.info(
            "GPU timing stage={} detail={} view={} context={} frames={}..{} samples={} gpuMs[avg={},max={}] submitCpuMs[avg={}]",
            key.stage, key.detail, key.view, key.context, window.firstFrame, window.lastFrame, window.count,
            window.total / (window.count * 1_000_000.0), window.maximum / 1_000_000.0,
            window.cpuTotal / (window.count * 1_000_000.0)));
        windows.clear();
        lastFlush = now;
    }

    private record Key(GpuStage stage, String detail, RenderViewKind view, long context) {}

    private static final class Window {
        long firstFrame = Long.MAX_VALUE;
        long lastFrame, count, total, maximum, cpuTotal;
    }
}
