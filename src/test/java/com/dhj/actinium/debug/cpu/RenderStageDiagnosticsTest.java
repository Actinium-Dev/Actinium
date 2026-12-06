package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.debugger.cpu.CpuStageRecorder;
import com.gtnewhorizons.angelica.debugger.cpu.CpuStageRecorderImpl;
import com.gtnewhorizons.angelica.debugger.cpu.LocalRenderProfilerImpl;
import com.gtnewhorizons.angelica.debugger.cpu.RenderStageDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.cpu.RenderStageDiagnosticsImpl.Workload;
import com.gtnewhorizons.angelica.glsm.debug.RenderStageDiagnostics;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class RenderStageDiagnosticsTest {
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(100);
    private final Output output = new Output();
    private final RenderProfiler profiler = new LocalRenderProfilerImpl(enabled::get, clock::get, output);
    private final List<Workload> workloads = new ArrayList<>();
    private final RenderStageDiagnostics stages = new RenderStageDiagnosticsImpl(profiler, clock::get, workloads::add);
    private final CpuStageRecorder frame = new CpuStageRecorderImpl(profiler, clock::get);

    @AfterEach
    void clearFrame() { RenderFrames.end(); }

    @Test
    void nestedPassRestoresOuterStageAndKeepsFrameAndPass() {
        long frameId = RenderFrames.begin();
        long outer = stages.beginWorld(2);
        clock.set(110);
        stages.nextWorldStage("sky");
        long inner = stages.beginWorld(0);
        clock.set(120);
        stages.nextWorldStage("clouds");
        clock.set(130);
        stages.endWorld(inner);
        clock.set(150);
        stages.nextWorldStage("terrain");
        clock.set(170);
        stages.endWorld(outer);
        assertEquals(List.of("world.stage.start", "world.stage.start", "world.stage.clouds", "world.stage.sky", "world.stage.terrain"),
            output.timings.stream().map(t -> t.point().name()).toList());
        assertEquals(List.of(10L, 10L, 10L, 40L, 20L), output.timings.stream().map(CpuTiming::elapsedNanos).toList());
        assertEquals(List.of("pass=2", "pass=0", "pass=0", "pass=2", "pass=2"),
            output.timings.stream().map(CpuTiming::detail).toList());
        assertTrue(output.timings.stream().allMatch(t -> t.frameId() == frameId));
    }

    @Test
    void disabledNestedPassDoesNotOverwriteOuterAndCleanupSurvivesToggle() {
        long outer = stages.beginWorld(2);
        stages.nextWorldStage("terrain");
        enabled.set(false);
        long inner = stages.beginWorld(0);
        stages.nextWorldStage("disabled");
        enabled.set(true);
        stages.endWorld(inner);
        clock.addAndGet(15);
        stages.endWorld(outer);
        assertEquals("world.stage.terrain", output.timings.getLast().point().name());
        assertEquals(2, output.timings.size());
        long next = stages.beginWorld(1);
        enabled.set(false);
        stages.endWorld(next);
        enabled.set(true);
        stages.nextWorldStage("orphan");
        assertEquals(2, output.timings.size());
    }

    @Test
    void invalidScopeOrderPreservesStack() {
        long outer = stages.beginWorld(0);
        long inner = stages.beginWorld(1);
        assertThrows(IllegalStateException.class, () -> stages.endWorld(outer));
        stages.endWorld(inner);
        stages.endWorld(outer);
        assertEquals(2, output.timings.size());
    }

    @Test
    void repeatedQueueChecksPreserveStartAndEndBeforeTick() {
        long frameId = RenderFrames.begin();
        frame.begin("scheduled-tasks");
        clock.set(120);
        frame.begin("scheduled-tasks");
        clock.set(140);
        frame.end("scheduled-tasks");
        long tick = profiler.beginCpu(ProfilePoint.TICK);
        clock.set(200);
        profiler.endCpu(tick);
        frame.finish();
        assertEquals(2, output.timings.size());
        CpuTiming tasks = output.timings.getFirst();
        assertEquals(100, tasks.startNanos());
        assertEquals(140, tasks.endNanos());
        assertEquals(frameId, tasks.frameId());
    }

    @Test
    void interruptedStagesCloseBeforeFrameAndDoNotLeakIntoNextFrame() {
        long frameId = RenderFrames.begin();
        long parent = profiler.beginCpu(ProfilePoint.FRAME);
        frame.begin("toast");
        clock.set(145);
        frame.finish();
        profiler.endCpu(parent);
        CpuTiming interrupted = output.timings.getFirst();
        assertEquals(parent, interrupted.parentToken());
        assertEquals(frameId, interrupted.frameId());
        assertEquals("interrupted at frame end", interrupted.detail());
        frame.end("toast");
        frame.finish();
        assertEquals(2, output.timings.size());
        assertEquals(0, profiler.snapshot().threads().getFirst().depth());
    }

    @Test
    void frameStageToggleClearsOldStart() {
        frame.begin("toast");
        enabled.set(false);
        frame.finish();
        enabled.set(true);
        clock.set(200);
        frame.begin("toast");
        clock.set(230);
        frame.end("toast");
        assertEquals(1, output.timings.size());
        assertEquals(30, output.timings.getFirst().elapsedNanos());
    }

    @Test
    void accumulatedWorkRetainsMetricsWithoutCreatingTimelineIntervals() {
        long firstFrame = RenderFrames.begin();
        stages.entities("visible", 0, 12, 9, 7, 6, 2, 1);
        long lastFrame = RenderFrames.begin();
        stages.entities("visible", 0, 20, 11, 8, 7, 1, 2);
        stages.terrain("solid", 50, 10, 5, 7, 15, 3, 4, 8);
        enabled.set(false);
        stages.poll(true);
        assertTrue(output.timings.isEmpty());
        assertEquals(2, workloads.size());
        Workload entities = workloads.getFirst();
        assertEquals(firstFrame, entities.firstFrame());
        assertEquals(lastFrame, entities.lastFrame());
        assertEquals(2, entities.samples());
        assertEquals(32, entities.totals().get("renderNanos"));
        assertEquals(20, entities.maxima().get("renderNanos"));
        assertEquals(20, entities.totals().get("checked"));
        assertEquals(15, entities.totals().get("visible"));
        assertEquals(13, entities.totals().get("rendered"));
        assertEquals(3, entities.totals().get("outlined"));
        assertEquals(3, entities.totals().get("multipass"));
        Workload terrain = workloads.getLast();
        assertEquals(50, terrain.totals().get("totalNanos"));
        assertEquals(10, terrain.totals().get("fillNanos"));
        assertEquals(5, terrain.totals().get("tessellationNanos"));
        assertEquals(7, terrain.totals().get("uniformsNanos"));
        assertEquals(15, terrain.totals().get("drawNanos"));
        assertEquals(3, terrain.totals().get("regions"));
        assertEquals(4, terrain.totals().get("batches"));
        assertEquals(8, terrain.totals().get("commands"));
        assertThrows(UnsupportedOperationException.class, () -> entities.totals().put("checked", 1L));
        stages.poll(true);
        assertEquals(2, workloads.size());
    }

    @Test
    void workerStagesAndWorkloadsKeepThreadIdentity() throws InterruptedException {
        long frameId = RenderFrames.begin();
        Thread worker = new Thread(() -> {
            long scope = stages.beginWorld(1);
            clock.addAndGet(25);
            stages.endWorld(scope);
            for (int i = 0; i < 80; i++) stages.entities("visible", 0, 2, 1, 1, 1, 0, 0);
        });
        worker.start();
        worker.join();
        stages.entities("visible", 0, 10, 1, 1, 1, 0, 0);
        stages.poll(true);
        assertEquals(worker.threadId(), output.timings.getFirst().threadId());
        assertEquals(frameId, output.timings.getFirst().frameId());
        assertEquals(2, workloads.size());
        Workload workerWork = workloads.stream().filter(w -> w.threadId() == worker.threadId()).findFirst().orElseThrow();
        assertEquals(80, workerWork.samples());
        assertEquals(160, workerWork.totals().get("renderNanos"));
    }

    @Test
    void renderGlobalUsesMeasuredStartAndActiveParent() {
        long parent = profiler.beginCpu(ProfilePoint.WORLD, 29);
        clock.set(180);
        stages.renderGlobal("entities", 0, 115);
        profiler.endCpu(parent);
        CpuTiming interval = output.timings.getFirst();
        assertEquals(115, interval.startNanos());
        assertEquals(180, interval.endNanos());
        assertEquals(parent, interval.parentToken());
        assertEquals(29, interval.frameId());
    }

    @Test
    void periodicReportsContinueAcrossRepeatedWindows() {
        for (int i = 0; i < 200; i++) {
            stages.entities("visible", 0, 1, 1, 1, 1, 0, 0);
            stages.poll(false);
            assertEquals(i, workloads.size());
            clock.addAndGet(1_000_000_000L);
            stages.poll(false);
        }
        assertEquals(200, workloads.size());
    }

    private static final class Output implements CpuProfileOutput {
        @Override public void task(TaskEvent event) { throw new AssertionError("Unexpected task event"); }
        final List<CpuTiming> timings = new ArrayList<>();
        @Override public synchronized void timing(CpuTiming timing) { timings.add(timing); }
        @Override public void snapshot(ProfileSnapshot snapshot) {}
    }
}
