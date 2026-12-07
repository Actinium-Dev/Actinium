package com.dhj.actinium.debug.gpu;

import com.gtnewhorizons.angelica.debugger.gpu.GpuQueryAccess;
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimingSink;
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimeline;
import org.mockito.MockMakers;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.gtnewhorizons.angelica.debugger.gpu.OpenGlGpuProfilerImpl;
import com.gtnewhorizons.angelica.glsm.profiling.GpuProfiler;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.RenderViewKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OpenGlGpuProfilerTest {
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicLong cpuClock = new AtomicLong(100);
    private final Queries queries = new Queries();
    private final Results results = new Results();

    private GpuProfiler profiler(int capacity) {
        return new OpenGlGpuProfilerImpl.Builder(queries, enabled::get, results)
            .clock(cpuClock::incrementAndGet).capacity(capacity).build();
    }

    @Test
    void externalTimelineSharesOriginalQueriesAndFinishesAfterOutputIsDisabled() {
        GpuTimeline timeline = mock(GpuTimeline.class, withSettings().mockMaker(MockMakers.PROXY));
        GpuTimeline.Zone zone = mock(GpuTimeline.Zone.class, withSettings().mockMaker(MockMakers.PROXY));
        when(timeline.begin(anyLong(), any(), any())).thenReturn(zone);
        GpuProfiler profiler = new OpenGlGpuProfilerImpl.Builder(queries, enabled::get, results).timeline(timeline).build();
        long token = profiler.begin(41, GpuStage.COMPOSITE);
        assertEquals(2, queries.created);
        queries.gpuClock = 900;
        enabled.set(false);
        profiler.end(token);
        verify(zone).end();
        profiler.poll();
        verify(zone, never()).complete(anyLong(), anyLong());
        queries.ready();
        profiler.poll();
        verify(zone).complete(100, 900);
        assertEquals(2, queries.reads);
        profiler.closeCurrentContext();
        verify(timeline).retire(results.timings.getFirst().contextGeneration());
    }

    @Test
    void disabledCollectionAndUnsupportedBackendNeverAllocateQueries() {
        GpuProfiler profiler = profiler(2);
        enabled.set(false);
        assertEquals(0, profiler.begin(8, GpuStage.FRAME_RENDER));
        assertEquals(0, profiler.beginView(RenderViewKind.WORLD));
        profiler.poll();
        profiler.closeCurrentContext();
        assertEquals(0, queries.contextReads);
        enabled.set(true);
        queries.context = null;
        assertEquals(0, profiler.begin(9, GpuStage.FRAME_RENDER));
        assertEquals(GpuProfiler.Capability.UNSUPPORTED, profiler.status().capability());
        assertEquals(0, queries.created);
        queries.context = new Object();
        queries.bits = 0;
        assertEquals(0, profiler.begin(10, GpuStage.FRAME_RENDER));
        assertEquals(0, queries.created);
        assertNull(profiler.latest(GpuStage.FRAME_RENDER));
    }

    @Test
    void pendingQueriesKeepOriginalFrameAndAreReadOnlyWhenBothResultsAreReady() {
        GpuProfiler profiler = profiler(1);
        long view = profiler.beginView(RenderViewKind.WORLD);
        long token = profiler.begin(41, GpuStage.COMPOSITE);
        queries.gpuClock = 900;
        profiler.end(token);
        profiler.endView(view);
        for (int i = 0; i < 10; i++) profiler.poll();
        assertEquals(0, queries.reads);
        queries.current().get(1).ready = true;
        profiler.poll();
        assertEquals(0, queries.reads);
        queries.ready();
        profiler.poll();
        GpuTiming timing = results.timings.getFirst();
        assertEquals(41, timing.frameId());
        assertEquals(view, timing.viewId());
        assertEquals(RenderViewKind.WORLD, timing.viewKind());
        assertEquals(800, timing.gpuNanos());
        assertEquals(1, timing.cpuEndNanos() - timing.cpuStartNanos());
        assertSame(timing, profiler.latest(GpuStage.COMPOSITE));
        assertSame(timing, profiler.latest(GpuStage.COMPOSITE));
        long next = profiler.begin(53, GpuStage.FINAL_PASS);
        profiler.end(next);
        assertEquals(2, queries.created);
        profiler.poll();
        assertEquals(1, results.timings.size());
        queries.ready();
        profiler.poll();
        assertEquals(53, results.timings.getLast().frameId());
    }

    @Test
    void capacityExhaustionRecordsLossWithoutReusingPendingQueries() {
        GpuProfiler profiler = profiler(1);
        long token = profiler.begin(8, GpuStage.FRAME_RENDER);
        profiler.end(token);
        assertEquals(0, profiler.begin(9, GpuStage.FRAME_OUTPUT));
        assertEquals(2, queries.created);
        assertEquals(GpuTiming.Outcome.OVERFLOW, results.timings.getFirst().outcome());
        assertEquals(9, results.timings.getFirst().frameId());
        assertEquals(1, profiler.status().overflow());
        queries.ready();
        profiler.poll();
        assertNotEquals(0, profiler.begin(10, GpuStage.FRAME_OUTPUT));
    }

    @Test
    void disablingFinishesOriginalIntervalsThenDeletesTheirQueries() {
        GpuProfiler profiler = profiler(2);
        long token = profiler.begin(30, GpuStage.FRAME_OUTPUT);
        enabled.set(false);
        profiler.end(token);
        profiler.poll();
        assertEquals(0, queries.deleted);
        assertEquals(0, profiler.begin(31, GpuStage.FRAME_RENDER));
        queries.ready();
        profiler.poll();
        assertEquals(2, queries.deleted);
        assertEquals(GpuTiming.Outcome.COMPLETED, results.timings.getFirst().outcome());
        assertEquals(0, profiler.status().pending());
        assertNull(profiler.latest(GpuStage.FRAME_OUTPUT));
        enabled.set(true);
        long next = profiler.begin(32, GpuStage.FRAME_OUTPUT);
        profiler.end(next);
        queries.ready();
        profiler.poll();
        assertEquals(results.timings.getFirst().contextGeneration(), results.timings.getLast().contextGeneration());
    }

    @Test
    void switchingContextsDoesNotReadOrDeleteAnotherContextsQueries() {
        GpuProfiler profiler = profiler(2);
        Object first = queries.context;
        long firstToken = profiler.begin(12, GpuStage.COMPOSITE);
        profiler.end(firstToken);
        queries.context = new Object();
        long secondToken = profiler.begin(13, GpuStage.FINAL_PASS);
        profiler.end(secondToken);
        queries.ready();
        profiler.poll();
        assertEquals(1, results.timings.size());
        assertEquals(13, results.timings.getFirst().frameId());
        profiler.closeCurrentContext();
        assertEquals(2, queries.deleted);
        assertEquals(1, profiler.status().pending());
        queries.context = first;
        profiler.closeCurrentContext();
        assertEquals(4, queries.deleted);
        assertEquals(GpuTiming.Outcome.CANCELLED, results.timings.getLast().outcome());
        assertEquals(12, results.timings.getLast().frameId());
        assertEquals(0, profiler.status().pending());
    }

    @Test
    void contextDestructionCancelsOpenAndPendingIntervals() {
        GpuProfiler profiler = profiler(3);
        profiler.begin(14, GpuStage.FRAME_RENDER);
        profiler.end(profiler.begin(14, GpuStage.FRAME_OUTPUT));
        profiler.closeCurrentContext();
        assertEquals(2, profiler.status().cancelled());
        assertEquals(0, profiler.status().pending());
        assertEquals(4, queries.deleted);
        assertTrue(results.timings.stream().allMatch(t -> t.outcome() == GpuTiming.Outcome.CANCELLED));
        profiler.closeCurrentContext();
        assertEquals(4, queries.deleted);
    }

    @Test
    void nestedAndShadowViewsRemainSeparateFromWorldHud() {
        GpuProfiler profiler = profiler(3);
        long world = profiler.beginView(RenderViewKind.WORLD);
        profiler.end(profiler.begin(50, GpuStage.TERRAIN_SOLID));
        long nested = profiler.beginView(RenderViewKind.WORLD);
        profiler.end(profiler.begin(50, GpuStage.TERRAIN_SOLID));
        assertThrows(IllegalStateException.class, () -> profiler.endView(world));
        profiler.endView(nested);
        long shadow = profiler.beginView(RenderViewKind.SHADOW);
        profiler.end(profiler.begin(50, GpuStage.TERRAIN_SOLID));
        enabled.set(false);
        profiler.endView(shadow);
        profiler.endView(world);
        enabled.set(true);
        queries.ready();
        profiler.poll();
        assertEquals(List.of(RenderViewKind.WORLD, RenderViewKind.NESTED_WORLD, RenderViewKind.SHADOW),
            results.timings.stream().map(GpuTiming::viewKind).toList());
        assertSame(results.timings.getFirst(), profiler.latest(GpuStage.TERRAIN_SOLID));
    }

    @Test
    void nativeDestructionOfUnboundContextCancelsWithoutTouchingCurrentDriver() {
        GpuProfiler profiler = profiler(1);
        Object destroyed = queries.context;
        profiler.end(profiler.begin(66, GpuStage.FRAME_RENDER));
        queries.context = new Object();
        int callsBefore = queries.contextReads;
        profiler.retireContext(destroyed);
        assertEquals(callsBefore, queries.contextReads);
        assertEquals(0, queries.deleted);
        assertEquals(0, queries.reads);
        assertEquals(0, profiler.status().pending());
        assertEquals(GpuTiming.Outcome.CANCELLED, results.timings.getFirst().outcome());
        assertEquals(66, results.timings.getFirst().frameId());
    }

    @Test
    void contextMayMoveToAnotherThreadAfterItsIntervalHasEnded() throws InterruptedException {
        GpuProfiler profiler = profiler(1);
        profiler.end(profiler.begin(67, GpuStage.FRAME_RENDER));
        queries.ready();
        Thread worker = new Thread(profiler::poll);
        worker.start();
        worker.join();
        assertEquals(1, results.timings.size());
        assertEquals(Thread.currentThread().threadId(), results.timings.getFirst().threadId());
    }

    @Test
    void intervalRequiresIssuingThreadAndContext() throws InterruptedException {
        GpuProfiler profiler = profiler(1);
        long token = profiler.begin(42, GpuStage.FRAME_RENDER);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try { profiler.end(token); } catch (Throwable thrown) { failure.set(thrown); }
        });
        other.start();
        other.join();
        assertInstanceOf(IllegalStateException.class, failure.get());
        Object original = queries.context;
        queries.context = new Object();
        assertThrows(IllegalStateException.class, () -> profiler.end(token));
        queries.context = original;
        profiler.end(token);
        queries.ready();
        profiler.poll();
        assertEquals(1, profiler.status().completed());
    }

    @Test
    void timestampWrapUsesCounterPrecisionAndInvalidDeltasRemainExplicit() {
        GpuProfiler profiler = profiler(1);
        queries.bits = 8;
        queries.gpuClock = 250;
        long token = profiler.begin(4, GpuStage.COMPOSITE);
        queries.gpuClock = 5;
        profiler.end(token);
        queries.ready();
        profiler.poll();
        assertEquals(11, results.timings.getFirst().gpuNanos());
        profiler.closeCurrentContext();
        queries.context = new Object();
        queries.bits = 64;
        queries.gpuClock = 20;
        token = profiler.begin(5, GpuStage.COMPOSITE);
        queries.gpuClock = 10;
        profiler.end(token);
        queries.ready();
        profiler.poll();
        assertEquals(GpuTiming.Outcome.INVALID, results.timings.getLast().outcome());
        assertNull(profiler.latest(GpuStage.COMPOSITE));
        assertEquals(1, profiler.status().invalid());
    }

    @Test
    void terrainPassesSharingASemanticKeepIndependentHudValues() {
        GpuProfiler profiler = profiler(2);
        long first = profiler.begin(70, GpuStage.TERRAIN_CUTOUT, "cutout-mipped");
        queries.gpuClock += 10;
        profiler.end(first);
        long second = profiler.begin(70, GpuStage.TERRAIN_CUTOUT, "cutout");
        queries.gpuClock += 20;
        profiler.end(second);
        queries.ready();
        profiler.poll();
        assertEquals(11, profiler.latest(GpuStage.TERRAIN_CUTOUT, "cutout-mipped").gpuNanos());
        assertEquals(21, profiler.latest(GpuStage.TERRAIN_CUTOUT, "cutout").gpuNanos());
    }

    private static final class Results implements GpuTimingSink {
        final List<GpuTiming> timings = new ArrayList<>();
        public void accept(GpuTiming timing) { timings.add(timing); }
        public void flush(boolean force) {}
    }

    private static final class Queries implements GpuQueryAccess {
        public long currentTimestamp() { return gpuClock; }
        Object context = new Object();
        int bits = 64, contextReads, created, deleted, reads;
        long gpuClock = 100;
        final Map<Object, Map<Integer, Query>> contexts = new IdentityHashMap<>();
        Map<Integer, Query> current() { return contexts.computeIfAbsent(context, ignored -> new HashMap<>()); }
        public Object context() { contextReads++; return context; }
        public int counterBits() { return bits; }
        public int create() {
            int id = current().size() + 1;
            current().put(id, new Query());
            created++;
            return id;
        }
        public void timestamp(int query) {
            current().get(query).value = gpuClock++;
            current().get(query).ready = false;
        }
        public boolean available(int query) { return current().get(query).ready; }
        public long result(int query) {
            assertTrue(current().get(query).ready, "Reading pending queries would block the render thread");
            reads++;
            return current().get(query).value;
        }
        public void delete(int query) { assertNotNull(current().remove(query)); deleted++; }
        void ready() { current().values().forEach(query -> query.ready = true); }
        private static final class Query { long value; boolean ready; }
    }
}
