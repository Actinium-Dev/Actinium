package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtRenderProfilerImpl;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtCpuProfileOutputImpl;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.profiler.ProfilerBackend;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class JgdtRenderProfilerTest {
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(100);
    private final Output output = new Output();
    private final RenderProfiler profiler = new JgdtRenderProfilerImpl(enabled::get, clock::get, output);

    @Test
    void nestingKeepsOriginalFrameAndEndsAfterCollectionIsDisabled() {
        long outer = profiler.beginCpu(ProfilePoint.FRAME, 41);
        clock.addAndGet(10);
        long inner = profiler.beginCpu(ProfilePoint.TICK, 41);
        enabled.set(false);
        assertEquals(0, profiler.beginCpu(ProfilePoint.WORLD, 42));
        clock.addAndGet(20);
        profiler.endCpu(inner);
        clock.addAndGet(30);
        profiler.endCpu(outer);
        assertEquals(2, output.timings.size());
        CpuTiming child = output.timings.getFirst();
        assertEquals(outer, child.parentToken());
        assertEquals(41, child.frameId());
        assertEquals(20, child.elapsedNanos());
        assertEquals(60, output.timings.getLast().elapsedNanos());
        profiler.poll(true);
        assertEquals(1, output.snapshots.size());
    }

    @Test
    void samplingCountsInvocationsWithoutExtrapolatingTime() {
        ProfilePoint fine = new ProfilePoint("fine", 3);
        for (int i = 0; i < 8; i++) {
            long token = profiler.beginCpu(fine, i);
            clock.addAndGet(7);
            profiler.endCpu(token);
        }
        assertEquals(List.of(7L, 7L), output.timings.stream().map(CpuTiming::elapsedNanos).toList());
        assertEquals(List.of(2L, 5L), output.timings.stream().map(CpuTiming::frameId).toList());
    }

    @Test
    void rejectedOutOfOrderEndPreservesTheStack() {
        long outer = profiler.beginCpu(ProfilePoint.FRAME, 1);
        long inner = profiler.beginCpu(ProfilePoint.TICK, 1);
        assertThrows(IllegalStateException.class, () -> profiler.endCpu(outer));
        profiler.endCpu(inner);
        profiler.endCpu(outer);
        assertEquals(2, output.timings.size());
        assertThrows(IllegalStateException.class, () -> profiler.endCpu(outer));
    }

    @Test
    void tokensCannotBeEndedOnAnotherThread() throws InterruptedException {
        long token = profiler.beginCpu(ProfilePoint.FRAME, 1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { profiler.endCpu(token); } catch (Throwable caught) { failure.set(caught); }
        });
        worker.start();
        worker.join();
        assertInstanceOf(IllegalStateException.class, failure.get());
        profiler.endCpu(token);
        assertEquals(1, output.timings.size());
    }

    @Test
    void pollingAndIndependentSnapshotsPreserveBusinessCounters() {
        long token = profiler.beginCpu(ProfilePoint.FRAME, 1);
        profiler.add(ProfileCounter.CHUNK_UPLOAD_BYTES, 24);
        profiler.set(ProfileGauge.CHUNK_WORKERS_BUSY, 2);
        clock.addAndGet(50);
        profiler.endCpu(token);
        ProfileSnapshot first = profiler.snapshot();
        profiler.poll(false);
        assertTrue(output.snapshots.isEmpty());
        clock.addAndGet(1_000_000_000L);
        profiler.poll(false);
        assertEquals(first.counters(), output.snapshots.getFirst().counters());
        assertEquals(first.counters(), profiler.snapshot().counters());
        assertEquals(first.gauges(), profiler.snapshot().gauges());
        assertThrows(UnsupportedOperationException.class, () -> first.counters().clear());
        profiler.poll(true);
        assertEquals(1, output.snapshots.size());
        profiler.add(ProfileCounter.CHUNK_UPLOAD_BYTES, 16);
        assertEquals(40, profiler.snapshot().counters().get(ProfileCounter.CHUNK_UPLOAD_BYTES));
        assertEquals(24, first.counters().get(ProfileCounter.CHUNK_UPLOAD_BYTES));
    }

    @Test
    void gaugesSumOwnersAndReleaseContributionsWhileDisabled() {
        Object first = new Object();
        Object second = new Object();
        profiler.set(ProfileGauge.CHUNK_QUEUE_LENGTH, first, 7);
        profiler.set(ProfileGauge.CHUNK_QUEUE_LENGTH, second, 4);
        assertEquals(11, profiler.snapshot().gauges().get(ProfileGauge.CHUNK_QUEUE_LENGTH));
        profiler.set(ProfileGauge.CHUNK_QUEUE_LENGTH, first, 3);
        assertEquals(7, profiler.snapshot().gauges().get(ProfileGauge.CHUNK_QUEUE_LENGTH));
        enabled.set(false);
        profiler.removeGaugeOwner(first);
        assertEquals(4, profiler.snapshot().gauges().get(ProfileGauge.CHUNK_QUEUE_LENGTH));
        profiler.removeGaugeOwner(second);
        assertEquals(0, profiler.snapshot().gauges().get(ProfileGauge.CHUNK_QUEUE_LENGTH));
    }

    @Test
    void childIntervalsInheritTheSubmittedFrameOfTheirWorkerTask() {
        long task = profiler.beginCpu(ProfilePoint.CHUNK_BUILD, 71, 25);
        long child = profiler.beginCpu(ProfilePoint.CHUNK_SORT);
        profiler.endCpu(child);
        profiler.endCpu(task);
        assertEquals(71, output.timings.getFirst().frameId());
        assertEquals(task, output.timings.getFirst().parentToken());
    }

    @Test
    void detailBelongsToTheCurrentTokenAndDoesNotLeakIntoReusedSlots() {
        long outer = profiler.beginCpu(ProfilePoint.WORLD, 7);
        profiler.detail(outer, "world");
        long inner = profiler.beginCpu(ProfilePoint.COMPOSITE, 7);
        assertThrows(IllegalStateException.class, () -> profiler.detail(outer, "wrong interval"));
        enabled.set(false);
        profiler.detail(inner, "pass");
        profiler.endCpu(inner);
        profiler.endCpu(outer);
        assertEquals("pass", output.timings.getFirst().detail());
        assertEquals("world", output.timings.getLast().detail());
        assertThrows(IllegalStateException.class, () -> profiler.detail(inner, "closed"));
        enabled.set(true);
        long reused = profiler.beginCpu(ProfilePoint.FRAME, 8);
        profiler.endCpu(reused);
        assertNull(output.timings.getLast().detail());
        profiler.detail(0, "skipped");
    }

    @Test
    void queuedTaskSeparatesWaitingFromExecution() {
        long token = profiler.beginCpu(ProfilePoint.CHUNK_BUILD, 19, 450);
        clock.addAndGet(25);
        profiler.endCpu(token);
        CpuTiming task = output.timings.getFirst();
        assertEquals(19, task.frameId());
        assertEquals(450, task.queueWaitNanos());
        assertEquals(25, task.elapsedNanos());
        long untimed = profiler.beginCpu(ProfilePoint.CHUNK_SORT, 20);
        profiler.endCpu(untimed);
        assertEquals(-1, output.timings.getLast().queueWaitNanos());
    }

    @Test
    void measuredIntervalsKeepTimestampsAndParentWithoutChangingTheStack() {
        ProfilePoint measured = new ProfilePoint("measured");
        long outer = profiler.beginCpu(ProfilePoint.CHUNK_BUILD, 71);
        clock.addAndGet(80);
        profiler.recordCpu(measured, 99, 110, 145, "upload");
        CpuTiming child = output.timings.getFirst();
        assertEquals(110, child.startNanos());
        assertEquals(145, child.endNanos());
        assertEquals(outer, child.parentToken());
        assertEquals(71, child.frameId());
        assertEquals(Thread.currentThread().threadId(), child.threadId());
        assertEquals("upload", child.detail());
        profiler.endCpu(outer);
        assertEquals(80, output.timings.getLast().elapsedNanos());

    }

    @Test
    void measuredIntervalsRetainWorkerFrameAndDurationAfterThreadExit() throws InterruptedException {
        ProfilePoint measured = new ProfilePoint("worker.measured");
        Thread worker = new Thread(() -> {
            profiler.recordCpu(measured, 42, 10, 30, null);
            profiler.recordCpu(measured, 43, 50, 80, null);
        });
        worker.start();
        worker.join();
        assertEquals(List.of(42L, 43L), output.timings.stream().map(CpuTiming::frameId).toList());
        assertTrue(output.timings.stream().allMatch(timing ->
            timing.threadId() == worker.threadId() && timing.parentToken() == 0));
        assertEquals(List.of(20L, 30L), output.timings.stream().map(CpuTiming::elapsedNanos).toList());
    }

    @Test
    void invalidMeasuredIntervalLeavesParentOpen() {
        ProfilePoint measured = new ProfilePoint("invalid");
        long outer = profiler.beginCpu(ProfilePoint.FRAME, 1);
        assertThrows(IllegalArgumentException.class, () -> profiler.recordCpu(measured, 1, 20, 10, null));
        profiler.endCpu(outer);
        assertEquals(1, output.timings.size());
    }

    @Test
    void disabledCallsDoNotEmitTimingsOrUpdateCounters() {
        enabled.set(false);
        assertEquals(0, profiler.beginCpu(ProfilePoint.FRAME, 1));
        profiler.endCpu(0);
        profiler.recordCpu(ProfilePoint.FRAME, 1, 10, 20, null);
        profiler.add(ProfileCounter.CHUNK_JOBS_SUBMITTED, 1);
        profiler.set(ProfileGauge.CHUNK_QUEUE_LENGTH, 2);
        profiler.poll(true);
        assertTrue(output.snapshots.isEmpty());
        assertTrue(output.timings.isEmpty());
        assertTrue(profiler.snapshot().counters().values().stream().allMatch(value -> value == 0));
        assertTrue(profiler.snapshot().gauges().values().stream().allMatch(value -> value == 0));
    }

    @Test
    void taskIdentitySurvivesThreadHandoffAndNestedMeasuredIntervals() throws Exception {
        var task = profiler.submitTask(ProfilePoint.CHUNK_BUILD, 50);
        clock.addAndGet(30);
        var failure = new AtomicReference<Throwable>();
        Thread worker = new Thread(() -> {
            try {
                long token = profiler.beginCpu(task.point(), task.frameId(), 30, task.id());
                profiler.taskEvent(task, TaskEvent.Stage.EXECUTION_STARTED, token, -1);
                long child = profiler.beginCpu(ProfilePoint.WORLD);
                profiler.recordCpu(ProfilePoint.TICK, 999, 131, 132, null);
                clock.addAndGet(10);
                profiler.endCpu(child);
                profiler.endCpu(token);
                profiler.taskEvent(task, TaskEvent.Stage.EXECUTED, token, -1);
            } catch (Throwable thrown) { failure.set(thrown); }
        });
        worker.start();
        worker.join();
        assertNull(failure.get());
        assertEquals(3, output.timings.size());
        for (var timing : output.timings) {
            assertEquals(task.id(), timing.taskId());
            assertEquals(50, timing.frameId());
            assertEquals(worker.threadId(), timing.threadId());
        }
        assertEquals(30, output.timings.getLast().queueWaitNanos());
        enabled.set(false);
        assertNull(profiler.submitTask(ProfilePoint.CHUNK_BUILD, 51));
        profiler.taskEvent(task, TaskEvent.Stage.UPLOAD_STARTED, 0, -1);
        profiler.taskEvent(task, TaskEvent.Stage.UPLOAD_SUBMITTED, 0, 1024);
        assertEquals(List.of(TaskEvent.Stage.QUEUED, TaskEvent.Stage.EXECUTION_STARTED, TaskEvent.Stage.EXECUTED,
            TaskEvent.Stage.UPLOAD_STARTED, TaskEvent.Stage.UPLOAD_SUBMITTED), output.tasks.stream().map(TaskEvent::stage).toList());
        assertEquals(1024, output.tasks.getLast().uploadBytes());
        assertEquals(Thread.currentThread().threadId(), output.tasks.getLast().threadId());
    }

    @Test
    void nestedTasksOverrideAndRestoreIdentityWithoutLeakingToLaterIntervals() {
        var first = profiler.submitTask(ProfilePoint.CHUNK_BUILD, 1);
        enabled.set(false);
        assertNull(profiler.submitTask(ProfilePoint.CHUNK_SORT, 2));
        enabled.set(true);
        var second = profiler.submitTask(ProfilePoint.CHUNK_SORT, 3);
        assertNotEquals(first.id(), second.id());
        long outer = profiler.beginCpu(first.point(), first.frameId(), 0, first.id());
        long inner = profiler.beginCpu(second.point(), second.frameId(), 0, second.id());
        profiler.endCpu(inner);
        long untracked = profiler.beginCpu(ProfilePoint.CHUNK_BUILD, 4, -1, 0);
        profiler.endCpu(untracked);
        long child = profiler.beginCpu(ProfilePoint.WORLD);
        profiler.endCpu(child);
        profiler.endCpu(outer);
        long later = profiler.beginCpu(ProfilePoint.FRAME, 5);
        profiler.endCpu(later);
        assertEquals(List.of(second.id(), 0L, first.id(), first.id(), 0L),
            output.timings.stream().map(CpuTiming::taskId).toList());
    }

    @Test
    void jgdtClosesTheBackendThatOpenedEachScopeAcrossConfigurationChanges() {
        Backend first = new Backend("first");
        Backend second = new Backend("second");
        Profiler.registerBackend(first);
        try {
            long outer = profiler.beginCpu(ProfilePoint.WORLD, 1);
            Profiler.unregisterBackend(first);
            Profiler.registerBackend(second);
            long inner = profiler.beginCpu(ProfilePoint.TICK, 1);
            enabled.set(false);
            profiler.endCpu(inner);
            profiler.endCpu(outer);
            assertEquals(first.opened, first.closed);
            assertEquals(second.opened, second.closed);
            assertEquals(1, first.closed.size());
            assertEquals(1, second.closed.size());
            assertNotSame(first.closed.getFirst(), second.closed.getFirst());
        } finally {
            Profiler.unregisterBackend(first);
            Profiler.unregisterBackend(second);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void backendFailureDuringCloseStillCompletesEvidenceAndAllowsNextInterval(boolean captureTiming) {
        output.timingEnabled = captureTiming;
        Backend backend = new Backend("failing");
        Profiler.registerBackend(backend);
        try {
            long token = profiler.beginCpu(ProfilePoint.WORLD, 1);
            backend.failClose = true;
            assertThrows(IllegalStateException.class, () -> profiler.endCpu(token));
            backend.failClose = false;
            long next = profiler.beginCpu(ProfilePoint.WORLD, 2);
            profiler.endCpu(next);
            assertEquals(captureTiming ? List.of(1L, 2L) : List.of(),
                output.timings.stream().map(CpuTiming::frameId).toList());
            assertTrue(output.timings.stream().allMatch(timing -> timing.parentToken() == 0));
            assertEquals(backend.opened, backend.closed);
        } finally {
            Profiler.unregisterBackend(backend);
        }
    }

    @Test
    void jgdtOnlyIntervalsKeepZonesFramesAndPlotsWithoutLocalTimingReads() {
        output.timingEnabled = false;
        AtomicLong clockReads = new AtomicLong();
        RenderProfiler collector = new JgdtRenderProfilerImpl(enabled::get, () -> {
            clockReads.incrementAndGet();
            return clock.get();
        }, output);
        long initialReads = clockReads.get();
        Backend backend = new Backend("jgdt-only");
        Profiler.registerBackend(backend);
        try {
            long frame = collector.beginCpu(ProfilePoint.FRAME, 7);
            long world = collector.beginCpu(ProfilePoint.WORLD, 7);
            assertThrows(IllegalStateException.class, () -> collector.endCpu(frame));
            collector.detail(world, "world");
            collector.recordCpu(new ProfilePoint("measured"), 7, 1_000_000, 3_000_000, null);
            collector.endCpu(world);
            collector.endCpu(frame);
            assertEquals(initialReads, clockReads.get());
            assertTrue(output.timings.isEmpty());
            assertEquals(2, backend.opened.size());
            assertEquals(List.of(backend.opened.getLast(), backend.opened.getFirst()), backend.closed);
            assertEquals(1, backend.frames);
            assertEquals(List.of(new Plot("measured.measured_ms", 2.0)), backend.plots);
        } finally {
            Profiler.unregisterBackend(backend);
        }
    }

    @Test
    void localTimingSelectionIsRetainedForEachIntervalAndResetWhenSlotsAreReused() {
        long retained = profiler.beginCpu(ProfilePoint.WORLD, 1);
        clock.addAndGet(10);
        output.timingEnabled = false;
        long skipped = profiler.beginCpu(ProfilePoint.TICK, 1);
        clock.addAndGet(20);
        output.timingEnabled = true;
        profiler.endCpu(skipped);
        output.timingEnabled = false;
        clock.addAndGet(30);
        profiler.endCpu(retained);
        assertEquals(1, output.timings.size());
        assertEquals(ProfilePoint.WORLD, output.timings.getFirst().point());
        assertEquals(60, output.timings.getFirst().elapsedNanos());

        long untimed = profiler.beginCpu(ProfilePoint.WORLD, 2);
        output.timingEnabled = true;
        profiler.endCpu(untimed);
        long resumed = profiler.beginCpu(ProfilePoint.WORLD, 3);
        clock.addAndGet(40);
        profiler.endCpu(resumed);
        assertEquals(List.of(1L, 3L), output.timings.stream().map(CpuTiming::frameId).toList());
        assertEquals(40, output.timings.getLast().elapsedNanos());
    }

    @Test
    void jgdtEventsPreserveTaskParentQueueAndEscapedDetails() {
        Backend backend = new Backend("correlation");
        Profiler.registerBackend(backend);
        try {
            RenderProfiler collector = new JgdtRenderProfilerImpl(enabled::get, clock::get,
                new JgdtCpuProfileOutputImpl());
            var task = collector.submitTask(ProfilePoint.WORLD, 71);
            long queueNanos = 2_000_000;
            long parent = collector.beginCpu(ProfilePoint.WORLD, task.frameId(), queueNanos, task.id());
            String detail = "section=\"5,6,7\"\nlayer=solid";
            collector.detail(parent, detail);
            long child = collector.beginCpu(ProfilePoint.TICK);
            clock.addAndGet(50);
            collector.endCpu(child);
            clock.addAndGet(25);
            collector.endCpu(parent);
            collector.taskEvent(task, TaskEvent.Stage.UPLOAD_SUBMITTED, parent, 64);
            collector.add(ProfileCounter.CHUNK_UPLOAD_BYTES, 64);
            collector.poll(true);

            List<JsonObject> events = backend.marks.stream()
                .map(value -> JsonParser.parseString(value).getAsJsonObject()).toList();
            assertEquals(List.of("cpu_task", "cpu_interval", "cpu_interval", "cpu_task"),
                events.stream().map(event -> event.get("type").getAsString()).toList());
            assertEquals(task.id(), events.getFirst().get("taskId").getAsLong());
            JsonObject inner = events.get(1);
            assertEquals(child, inner.get("token").getAsLong());
            assertEquals(parent, inner.get("parentToken").getAsLong());
            assertEquals(task.id(), inner.get("taskId").getAsLong());
            assertEquals(task.frameId(), inner.get("frameId").getAsLong());
            JsonObject outer = events.get(2);
            assertEquals(detail, outer.get("detail").getAsString());
            assertEquals(queueNanos, outer.get("queueWaitNanos").getAsLong());
            assertEquals(75, outer.get("endNanos").getAsLong() - outer.get("startNanos").getAsLong());
            assertEquals(parent, events.getLast().get("cpuToken").getAsLong());
            assertEquals("UPLOAD_SUBMITTED", events.getLast().get("stage").getAsString());
            assertEquals(64, events.getLast().get("uploadBytes").getAsLong());
            assertEquals(List.of(new Plot(ProfilePoint.WORLD.name() + ".queue_wait_ms", 2.0)), backend.plots);
            assertEquals(64L, backend.integerPlots.get(ProfileCounter.CHUNK_UPLOAD_BYTES.name()));
            assertEquals(2, backend.closed.size());
        } finally {
            Profiler.unregisterBackend(backend);
        }
    }

    private record Plot(String name, double value) {}

    private static final class Backend implements ProfilerBackend {
        private final String name;
        private final List<Object> opened = new ArrayList<>();
        private final List<Object> closed = new ArrayList<>();
        private final List<Plot> plots = new ArrayList<>();
        private final List<String> marks = new ArrayList<>();
        private final Map<String, Long> integerPlots = new HashMap<>();
        private int frames;
        private boolean failClose;

        Backend(String name) { this.name = name; }
        @Override public String getName() { return name; }
        @Override public boolean isAvailable() { return true; }
        @Override public Object pushZone(String name, int color) {
            Object token = new Object();
            opened.add(token);
            return token;
        }
        @Override public void popZone(Object token) {
            closed.add(token);
            if (failClose) throw new IllegalStateException("Backend close failed");
        }
        @Override public void mark(String name, int color) { marks.add(name); }
        @Override public void frameMark() { frames++; }
        @Override public void plot(String name, double value) { plots.add(new Plot(name, value)); }
        @Override public void plot(String name, long value) { integerPlots.put(name, value); }
        @Override public void setThreadName(String name) {}
    }

    private static final class Output implements CpuProfileOutput {
        boolean timingEnabled = true;
        @Override public boolean capturesTimings() { return timingEnabled; }
        final List<TaskEvent> tasks = new ArrayList<>();
        @Override public synchronized void task(TaskEvent event) { tasks.add(event); }
        final List<CpuTiming> timings = new ArrayList<>();
        final List<ProfileSnapshot> snapshots = new ArrayList<>();
        @Override public synchronized void timing(CpuTiming timing) { timings.add(timing); }
        @Override public synchronized void snapshot(ProfileSnapshot snapshot) { snapshots.add(snapshot); }
    }
}
