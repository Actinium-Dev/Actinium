package com.dhj.actinium.debug.low;

import com.gtnewhorizons.angelica.debugger.low.FrameSample;
import com.gtnewhorizons.angelica.debugger.low.LowFrameCapture;
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitor;
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitorImpl;
import com.gtnewhorizons.angelica.debugger.low.LowFrameReports;
import com.gtnewhorizons.angelica.debugger.low.LowFrameSettings;
import com.gtnewhorizons.angelica.debugger.low.LowFrameStatistics;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LowFrameMonitorTest {
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final Reports reports = new Reports();
    private final LowFrameMonitor monitor = new LowFrameMonitorImpl(clock::get, reports);
    private final LowFrameSettings settings = new LowFrameSettings(100, 15, 150, 4, 1, 2, 1, 2, 0, 1, 10, 200);
    private long frameId;

    @Test
    void lowStatisticsUseSlowestFrameMeanAndSeparateInsufficientSamples() {
        List<FrameSample> frames = new ArrayList<>();
        long now = 0;
        for (int i = 0; i < 1000; i++) {
            long duration = (i < 990 ? 10 : 50) * 1_000_000L;
            frames.add(new FrameSample(i, now, now + duration, FrameSample.State.GAMEPLAY, 1));
            now += duration;
        }
        frames.add(new FrameSample(1000, now, now + 9_000_000_000L, FrameSample.State.PAUSED, 1));
        LowFrameStatistics stats = LowFrameStatistics.of(frames);
        assertEquals(1000, stats.samples());
        assertEquals(20.0, stats.onePercentFps());
        assertEquals(20.0, stats.pointOnePercentFps());
        assertEquals(1000e9 / now, stats.averageFps());
        assertNull(LowFrameStatistics.of(frames.subList(0, 99)).onePercentFps());
        assertNull(LowFrameStatistics.of(frames.subList(0, 999)).pointOnePercentFps());
    }

    @Test
    void spikeKeepsBeforeAndAfterEvidenceMergesRepeatsAndWaitsForGpuBudget() {
        for (int i = 0; i < 20; i++) frame(10, FrameSample.State.GAMEPLAY);
        frame(120, FrameSample.State.GAMEPLAY);
        long triggerFrame = frameId;
        frame(140, FrameSample.State.GAMEPLAY);
        for (int i = 0; i < 86; i++) frame(10, FrameSample.State.GAMEPLAY);
        assertTrue(reports.captures.isEmpty());
        CpuTiming delayed = new CpuTiming(123, 0, triggerFrame, 1, ProfilePoint.CHUNK_UPLOAD,
            clock.get() - 1_000_000_000L, clock.get() - 900_000_000L, -1, "upload", 1);
        monitor.cpu(delayed);
        for (int i = 0; i < 20; i++) frame(10, FrameSample.State.GAMEPLAY);
        assertEquals(1, reports.captures.size());
        LowFrameCapture capture = reports.captures.getFirst();
        assertEquals(2, capture.triggerCount());
        assertTrue(capture.evidence().stream().anyMatch(item -> item.value().equals(delayed)));
        List<FrameSample> frames = capture.evidence().stream().map(item -> item.value())
            .filter(FrameSample.class::isInstance).map(FrameSample.class::cast).toList();
        assertTrue(frames.stream().anyMatch(frame -> frame.frameId() < triggerFrame));
        assertTrue(frames.stream().anyMatch(frame -> frame.frameId() > triggerFrame));
        frame(120, FrameSample.State.GAMEPLAY);
        monitor.close();
        assertEquals(1, reports.captures.size());
    }

    @Test
    void nonGameplaySpikesAreExcludedAndDisablingExportsThePartialCapture() {
        frame(200, FrameSample.State.LOADING);
        frame(200, FrameSample.State.PAUSED);
        frame(200, FrameSample.State.BACKGROUND);
        assertTrue(reports.captures.isEmpty());
        frame(110, FrameSample.State.GAMEPLAY);
        monitor.beginFrame(++frameId, null, FrameSample.State.GAMEPLAY, Map.of());
        assertEquals(1, reports.captures.size());
        assertTrue(reports.captures.getFirst().interrupted());
        assertEquals(0, monitor.sessionId());
    }

    @Test
    void retainsWorkerExecutionOverlappingCaptureEvenWhenItsSubmissionFrameIsOlder() {
        for (int i = 0; i < 400; i++) frame(10, FrameSample.State.GAMEPLAY);
        long start = clock.get();
        frame(120, FrameSample.State.GAMEPLAY);
        CpuTiming worker = new CpuTiming(701, 0, 1, 12, ProfilePoint.TICK, start, clock.get(), -1, null, 50);
        monitor.cpu(worker);
        monitor.close();
        assertTrue(reports.captures.getFirst().evidence().stream().anyMatch(item -> item.value().equals(worker)));
        assertFalse(reports.captures.getFirst().evidence().stream().anyMatch(item ->
            item.value() instanceof FrameSample sample && sample.frameId() == 1));
    }

    @Test
    void historyBudgetReportsEvictionAndOversizedEvidence() {
        frame(110, FrameSample.State.GAMEPLAY);
        for (int i = 0; i < 10_000; i++) {
            monitor.cpu(new CpuTiming(i + 1, 0, frameId, 1, ProfilePoint.TICK,
                clock.get(), clock.get() + 1, -1, null, 0));
        }
        monitor.cpu(new CpuTiming(10001, 0, frameId, 1, ProfilePoint.TICK,
            clock.get(), clock.get() + 1, -1, "x".repeat(600_000), 0));
        monitor.close();
        LowFrameCapture capture = reports.captures.getFirst();
        assertTrue(capture.evictedEvents() > 0);
        assertEquals(1, capture.oversizedEvents());
        assertTrue(capture.evidence().stream().mapToLong(item -> item.estimatedBytes()).sum() <= settings.historyBytes());
    }

    @Test
    void sustainedDeclineTriggersAfterStableBaselineAndSeparateRecentWindow() {
        for (int i = 0; i < 1000; i++) frame(5, FrameSample.State.GAMEPLAY);
        for (int i = 0; i < 150; i++) frame(20, FrameSample.State.GAMEPLAY);
        monitor.close();
        assertFalse(reports.captures.isEmpty());
        assertTrue(reports.captures.getFirst().triggers().contains("sustained_low_decline"));
        assertTrue(reports.captures.getFirst().baseline().onePercentFps()
            > reports.captures.getFirst().recent().onePercentFps());
    }

    private void frame(long millis, FrameSample.State state) {
        monitor.beginFrame(++frameId, settings, state, Map.of("backend", "test"));
        clock.addAndGet(millis * 1_000_000L);
        monitor.endFrame(true);
    }

    private static final class Reports implements LowFrameReports {
        private final List<LowFrameCapture> captures = new ArrayList<>();
        @Override public boolean submit(LowFrameCapture capture) { captures.add(capture); return true; }
        @Override public void close() {}
    }
}
