package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Emits all populated timing windows and maintains a baseline belonging only to this log consumer. */
public final class CpuProfileLogImpl implements CpuProfileOutput {
    private static final Logger LOGGER = LogManager.getLogger("Actinium CPU timings");
    private final Map<Key, Window> windows = new LinkedHashMap<>();
    private final Map<ProfileCounter, Long> counters = new EnumMap<>(ProfileCounter.class);

    @Override public boolean capturesTimings() { return true; }

    @Override
    public void task(TaskEvent event) {
        LOGGER.info(
            "CPU task id={} point={} submittedFrame={} submittedNanos={} stage={} frame={} thread={} timestampNanos={} cpuToken={} uploadBytes={}",
            event.task().id(), event.task().point(), event.task().frameId(), event.task().submittedNanos(),
            event.stage(), event.frameId(), event.threadId(), event.timestampNanos(), event.cpuToken(), event.uploadBytes());
    }

    @Override
    public synchronized void timing(CpuTiming timing) {
        Window window = windows.computeIfAbsent(new Key(timing.threadId(), timing.point(), timing.detail()), ignored -> new Window());
        window.samples++;
        window.total += timing.elapsedNanos();
        window.maximum = Math.max(window.maximum, timing.elapsedNanos());
        window.firstFrame = Math.min(window.firstFrame, timing.frameId());
        window.lastFrame = Math.max(window.lastFrame, timing.frameId());
        if (timing.queueWaitNanos() >= 0) {
            window.queuedSamples++;
            window.queueTotal += timing.queueWaitNanos();
            window.queueMaximum = Math.max(window.queueMaximum, timing.queueWaitNanos());
        }
    }

    @Override
    public synchronized void snapshot(ProfileSnapshot snapshot) {
        windows.forEach((key, window) -> {
            LOGGER.info(
            "CPU timing point={} detail={} thread={} frames={}..{} samples={} samplePeriod={} ms[avg={},max={},sampledTotal={}]",
            key.point.name(), key.detail, key.thread, window.firstFrame, window.lastFrame, window.samples,
            key.point.samplePeriod(), window.total / (window.samples * 1_000_000.0),
            window.maximum / 1_000_000.0, window.total / 1_000_000.0);
            if (window.queuedSamples != 0) {
                LOGGER.info("CPU queue point={} thread={} frames={}..{} samples={} ms[avg={},max={}]",
                    key.point.name(), key.thread, window.firstFrame, window.lastFrame, window.queuedSamples,
                    window.queueTotal / (window.queuedSamples * 1_000_000.0), window.queueMaximum / 1_000_000.0);
            }
        });
        windows.clear();
        snapshot.counters().forEach((counter, value) -> {
            long delta = value - counters.getOrDefault(counter, 0L);
            if (delta != 0) LOGGER.info("CPU workload counter={} delta={} total={}", counter, delta, value);
            counters.put(counter, value);
        });
        LOGGER.info("CPU workload gauges={}", snapshot.gauges());
    }

    private record Key(long thread, ProfilePoint point, String detail) {}
    private static final class Window {
        long firstFrame = Long.MAX_VALUE;
        long lastFrame, samples, total, maximum;
        long queuedSamples, queueTotal, queueMaximum;
    }
}
