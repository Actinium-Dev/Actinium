package com.dhj.actinium.debug.low;

import com.gtnewhorizons.angelica.debugger.low.FrameSample;
import com.gtnewhorizons.angelica.debugger.low.LowFrameCapture;
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitor;
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitorImpl;
import com.gtnewhorizons.angelica.debugger.low.LowFramePresentationsImpl;
import com.gtnewhorizons.angelica.debugger.low.LowFrameReports;
import com.gtnewhorizons.angelica.debugger.low.LowFrameSettings;
import com.gtnewhorizons.angelica.debugger.low.PresentationSample;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationDiagnostics;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationOutcome;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationTrace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LowFramePresentationsTest {
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final List<LowFrameCapture> captures = new ArrayList<>();
    private final LowFrameMonitor monitor = new LowFrameMonitorImpl(clock::get, new LowFrameReports() {
        @Override public boolean submit(LowFrameCapture capture) { captures.add(capture); return true; }
        @Override public void close() {}
    });
    private final LowFrameSettings settings = new LowFrameSettings(100, 33, 150, 4, 1, 2, 1, 0, 0, 1, 10, 0);

    @Test
    void preservesSubmittingFrameAndRoutesFlightEventsAcrossThreads() throws Exception {
        List<String> flight = new ArrayList<>();
        PresentationDiagnostics diagnostics = new LowFramePresentationsImpl(monitor, (frame, submission, time, loading) ->
            new PresentationTrace() {
                @Override public void begin() { flight.add("begin"); }
                @Override public void finish(PresentationOutcome outcome) { flight.add(outcome.name()); }
            }, clock::get);
        monitor.beginFrame(41, settings, FrameSample.State.GAMEPLAY, Map.of());
        PresentationTrace trace = diagnostics.capture(41, 101, clock.get(), false);
        clock.addAndGet(150_000_000);
        monitor.endFrame(true);
        Thread presenter = new Thread(() -> {
            trace.begin();
            clock.addAndGet(5_000_000);
            trace.finish(PresentationOutcome.COMPLETED);
        });
        presenter.start();
        presenter.join();
        monitor.close();
        assertEquals(List.of("begin", "COMPLETED"), flight);
        PresentationSample sample = samples(captures.getFirst()).getFirst();
        assertEquals(41, sample.frameId());
        assertEquals(101, sample.submissionId());
        assertEquals(150_000_000L, sample.startedNanos() - sample.requestedNanos());
        assertEquals(5_000_000L, sample.finishedNanos() - sample.startedNanos());
        assertThrows(IllegalStateException.class, () -> trace.finish(PresentationOutcome.COMPLETED));
    }

    @Test
    void ignoresOldSessionsAndPreservesSkippedRequestsWithoutStartTimes() {
        PresentationDiagnostics diagnostics = new LowFramePresentationsImpl(monitor, (f, s, t, l) -> null, clock::get);
        assertNull(diagnostics.capture(1, 1, clock.get(), false));
        monitor.beginFrame(1, settings, FrameSample.State.GAMEPLAY, Map.of());
        PresentationTrace old = diagnostics.capture(1, 10, clock.get(), false);
        clock.addAndGet(120_000_000);
        monitor.endFrame(true);
        monitor.beginFrame(2, null, FrameSample.State.GUI, Map.of());
        monitor.beginFrame(3, settings, FrameSample.State.GAMEPLAY, Map.of());
        old.finish(PresentationOutcome.COMPLETED);
        diagnostics.capture(3, 30, clock.get(), false).finish(PresentationOutcome.SKIPPED);
        clock.addAndGet(120_000_000);
        monitor.endFrame(true);
        monitor.close();
        assertEquals(2, captures.size());
        assertTrue(samples(captures.getFirst()).isEmpty());
        List<PresentationSample> retained = samples(captures.getLast());
        assertEquals(1, retained.size());
        assertEquals(30, retained.getFirst().submissionId());
        assertNull(retained.getFirst().startedNanos());
        assertEquals(PresentationOutcome.SKIPPED, retained.getFirst().outcome());
    }

    private static List<PresentationSample> samples(LowFrameCapture capture) {
        return capture.evidence().stream().map(item -> item.value()).filter(PresentationSample.class::isInstance)
            .map(PresentationSample.class::cast).toList();
    }
}
