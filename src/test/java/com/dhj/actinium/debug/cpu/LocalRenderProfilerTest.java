package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.debugger.cpu.LocalRenderProfilerImpl;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class LocalRenderProfilerTest {
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(100);
    private final Output output = new Output();
    private final RenderProfiler profiler = new LocalRenderProfilerImpl(enabled::get, clock::get, output);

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
        assertEquals(0, profiler.snapshot().threads().getFirst().depth());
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
        var stats = profiler.snapshot().totals().get(fine);
        assertEquals(8, stats.observed());
        assertEquals(2, stats.sampled());
        assertEquals(14, stats.totalNanos());
        assertEquals(7, stats.maximumNanos());
        assertEquals(List.of(2L, 5L), output.timings.stream().map(CpuTiming::frameId).toList());
    }

    @Test
    void rejectedOutOfOrderEndPreservesTheStack() {
        long outer = profiler.beginCpu(ProfilePoint.FRAME, 1);
        long inner = profiler.beginCpu(ProfilePoint.TICK, 1);
        assertThrows(IllegalStateException.class, () -> profiler.endCpu(outer));
        assertEquals(2, profiler.snapshot().threads().getFirst().depth());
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
    void completedThreadsRetainTotalsWithoutRetainingThreadIdentities() throws InterruptedException {
        CountDownLatch recorded = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                long token = profiler.beginCpu(ProfilePoint.CHUNK_BUILD, 72);
                clock.addAndGet(17);
                profiler.endCpu(token);
                recorded.countDown();
                release.await();
            } catch (Throwable caught) {
                failure.set(caught);
                recorded.countDown();
            }
        });
        worker.start();
        recorded.await();
        ProfileSnapshot before;
        try {
            before = profiler.snapshot();
        } finally {
            release.countDown();
            worker.join();
        }
        assertNull(failure.get());
        ProfileSnapshot after = profiler.snapshot();
        assertEquals(before.totals(), after.totals());
        assertEquals(after.totals(), profiler.snapshot().totals());
        assertTrue(after.threads().stream().noneMatch(thread -> thread.threadId() == worker.threadId()));
        assertEquals(72, output.timings.getFirst().frameId());
    }

    @Test
    void pollingAndIndependentSnapshotsDoNotDrainCumulativeStats() {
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
        assertEquals(first.totals(), output.snapshots.getFirst().totals());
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
        assertEquals(1, profiler.snapshot().threads().getFirst().depth());
        profiler.endCpu(outer);
        assertEquals(80, output.timings.getLast().elapsedNanos());
        var stats = profiler.snapshot().totals().get(measured);
        assertEquals(1, stats.observed());
        assertEquals(1, stats.sampled());
        assertEquals(35, stats.totalNanos());
        assertEquals(0, profiler.snapshot().threads().getFirst().depth());
    }

    @Test
    void measuredIntervalsRetainWorkerFrameAndTotalsAfterThreadExit() throws InterruptedException {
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
        var stats = profiler.snapshot().totals().get(measured);
        assertEquals(2, stats.sampled());
        assertEquals(50, stats.totalNanos());
        assertEquals(30, stats.maximumNanos());
        assertEquals(stats, profiler.snapshot().totals().get(measured));
    }

    @Test
    void invalidMeasuredIntervalLeavesParentAndStatsIntact() {
        ProfilePoint measured = new ProfilePoint("invalid");
        long outer = profiler.beginCpu(ProfilePoint.FRAME, 1);
        assertThrows(IllegalArgumentException.class, () -> profiler.recordCpu(measured, 1, 20, 10, null));
        assertFalse(profiler.snapshot().totals().containsKey(measured));
        assertEquals(1, profiler.snapshot().threads().getFirst().depth());
        profiler.endCpu(outer);
        assertEquals(1, output.timings.size());
    }

    @Test
    void disabledCallsDoNotCreateThreadStateOrUpdateCounters() {
        enabled.set(false);
        assertEquals(0, profiler.beginCpu(ProfilePoint.FRAME, 1));
        profiler.endCpu(0);
        profiler.recordCpu(ProfilePoint.FRAME, 1, 10, 20, null);
        profiler.add(ProfileCounter.CHUNK_JOBS_SUBMITTED, 1);
        profiler.set(ProfileGauge.CHUNK_QUEUE_LENGTH, 2);
        profiler.poll(true);
        assertTrue(output.snapshots.isEmpty());
        assertTrue(profiler.snapshot().threads().isEmpty());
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

    private static final class Output implements CpuProfileOutput {
        final List<TaskEvent> tasks = new ArrayList<>();
        @Override public synchronized void task(TaskEvent event) { tasks.add(event); }
        final List<CpuTiming> timings = new ArrayList<>();
        final List<ProfileSnapshot> snapshots = new ArrayList<>();
        @Override public synchronized void timing(CpuTiming timing) { timings.add(timing); }
        @Override public synchronized void snapshot(ProfileSnapshot snapshot) { snapshots.add(snapshot); }
    }
}
