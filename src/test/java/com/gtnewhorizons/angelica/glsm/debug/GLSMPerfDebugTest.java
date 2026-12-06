package com.gtnewhorizons.angelica.glsm.debug;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.QuadConverter;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.Stage;
import com.gtnewhorizons.angelica.glsm.profiling.DebugCounters;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import com.gtnewhorizons.angelica.debugger.cpu.GlPerfDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.cpu.LocalRenderProfilerImpl;
import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(10)
class GLSMPerfDebugTest {
    private final AtomicBoolean available = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(100);
    private final List<CpuTiming> timings = new ArrayList<>();
    private final List<String> reports = new ArrayList<>();
    private final RenderProfiler profiler = new LocalRenderProfilerImpl(available::get, clock::get, new CpuProfileOutput() {
        @Override public void task(TaskEvent event) { throw new AssertionError("Unexpected task event"); }
        @Override public synchronized void timing(CpuTiming timing) { timings.add(timing); }
        @Override public void snapshot(ProfileSnapshot snapshot) {}
    });
    private final GlPerfDiagnostics diagnostics = new GlPerfDiagnosticsImpl(profiler, available::get, clock::get,
        GLSMPerfDebugHooks::getExtraStats, reports::add);

    @BeforeEach
    void install() {
        GLSMPerfDebug.install(diagnostics);
        GLSMPerfDebugHooks.setConfiguredEnabled(true);
    }

    @AfterEach
    void cleanup() {
        GLSMPerfDebugHooks.setConfiguredEnabled(false);
        GLSMPerfDebugHooks.setExtraStatsSupplier(null);
        GLSMPerfDebugHooks.setEnabledChangeListener(null);
    }

    @Test
    void appliesRuntimeConfigurationAndArtifactCapability() {
        assertTrue(GLSMPerfDebug.isEnabled());
        GLSMPerfDebugHooks.setConfiguredEnabled(false);
        assertFalse(GLSMPerfDebug.isEnabled());
        assertEquals(0, GLSMPerfDebug.begin(Stage.STREAM_FENCE_CREATE));
        available.set(false);
        GLSMPerfDebugHooks.setConfiguredEnabled(true);
        assertFalse(GLSMPerfDebug.isEnabled());
        available.set(true);
        GLSMPerfDebugHooks.setConfiguredEnabled(true);
        assertTrue(GLSMPerfDebug.isEnabled());
    }

    @Test
    void closesEmptyTessellatorDrawSample() {
        runUntilSampled(Stage.STREAM_DRAW, () -> {
            EmptyTessellatorData tessellator = new EmptyTessellatorData();
            assertEquals(28, TessellatorStreamingDrawer.draw(tessellator));
            assertTrue(tessellator.reset);
            assertFalse(tessellator.drawing);
        });
    }

    @Test
    void failedTessellatorReadStillResetsTheDrawAndClosesItsSample() {
        runUntilSampled(Stage.STREAM_DRAW, () -> {
            EmptyTessellatorData tessellator = new EmptyTessellatorData();
            IllegalStateException failure = new IllegalStateException("Unreadable vertex index");
            tessellator.readFailure = failure;
            assertSame(failure, assertThrows(IllegalStateException.class,
                () -> TessellatorStreamingDrawer.draw(tessellator)));
            assertTrue(tessellator.reset);
            assertFalse(tessellator.drawing);
        });
    }

    @Test
    void closesMissingFormatDirectDrawSample() {
        DirectTessellator tessellator = new DirectTessellator(ByteBuffer.allocateDirect(1));
        runUntilSampled(Stage.STREAM_DRAW_DIRECT, () -> TessellatorStreamingDrawer.drawDirect(tessellator));
    }

    @Test
    void closesEmptyDirectDrawSample() {
        DirectTessellator tessellator = new DirectTessellator(ByteBuffer.allocateDirect(1));
        tessellator.setVertexFormat(DefaultVertexFormat.ALL_FORMATS[0]);
        runUntilSampled(Stage.STREAM_DRAW_DIRECT, () -> TessellatorStreamingDrawer.drawDirect(tessellator));
    }

    @Test
    void closesEmptyQuadElementsSample() {
        runUntilSampled(Stage.QUAD_ELEMENTS,
            () -> QuadConverter.drawQuadElementsAsTriangles(0, GL11.GL_UNSIGNED_INT, 0L));
    }

    @Test
    void concatenatesMultipleStatsProvidersInRegistrationOrder() {
        GLSMPerfDebugHooks.addStatsProvider(() -> "alpha=1");
        GLSMPerfDebugHooks.addStatsProvider(() -> "beta=2");

        assertEquals("alpha=1 beta=2", GLSMPerfDebugHooks.getExtraStats());
    }

    @Test
    void skipsEmptyProviderOutputWhenConcatenating() {
        GLSMPerfDebugHooks.addStatsProvider(() -> "");
        GLSMPerfDebugHooks.addStatsProvider(() -> "beta=2");
        GLSMPerfDebugHooks.addStatsProvider(() -> "");

        assertEquals("beta=2", GLSMPerfDebugHooks.getExtraStats());
    }

    @Test
    void removedStatsProviderNoLongerContributesToReport() {
        Supplier<String> removed = () -> "gone=1";
        GLSMPerfDebugHooks.addStatsProvider(removed);
        GLSMPerfDebugHooks.addStatsProvider(() -> "kept=2");

        assertTrue(GLSMPerfDebugHooks.removeStatsProvider(removed));

        assertEquals("kept=2", GLSMPerfDebugHooks.getExtraStats());
    }

    @Test
    void setExtraStatsSupplierReplacesRegisteredProviders() {
        GLSMPerfDebugHooks.addStatsProvider(() -> "first=1");
        GLSMPerfDebugHooks.addStatsProvider(() -> "second=2");

        GLSMPerfDebugHooks.setExtraStatsSupplier(() -> "single=3");

        assertEquals("single=3", GLSMPerfDebugHooks.getExtraStats());
    }

    @Test
    void stagesUseSharedCollectorAndCloseAfterDisabling() {
        long outer = GLSMPerfDebug.begin(Stage.SHADOW_RENDER);
        clock.addAndGet(30);
        long inner = GLSMPerfDebug.begin(Stage.SHADOW_ENTITIES);
        clock.addAndGet(50);
        GLSMPerfDebugHooks.setConfiguredEnabled(false);
        GLSMPerfDebug.end(Stage.SHADOW_ENTITIES, inner);
        GLSMPerfDebug.end(Stage.SHADOW_RENDER, outer);
        assertEquals(2, timings.size());
        assertEquals(outer, timings.getFirst().parentToken());
        assertEquals(50, timings.getFirst().elapsedNanos());
        assertEquals(80, timings.getLast().elapsedNanos());
        assertEquals(0, profiler.snapshot().threads().getFirst().depth());
    }

    @Test
    void fineStagesSampleWhileShadowStagesRecordEveryCall() {
        for (int i = 0; i < 1000; i++) {
            GLSMPerfDebug.end(Stage.STREAM_DRAW, GLSMPerfDebug.begin(Stage.STREAM_DRAW));
            GLSMPerfDebug.end(Stage.SHADOW_RENDER, GLSMPerfDebug.begin(Stage.SHADOW_RENDER));
        }
        assertTrue(sampled(Stage.STREAM_DRAW) > 0);
        assertTrue(sampled(Stage.STREAM_DRAW) < sampled(Stage.SHADOW_RENDER));
        assertEquals(1000, sampled(Stage.SHADOW_RENDER));
    }

    @Test
    void explicitFenceTimingsPreserveDurationsAndOwner() {
        GLSMPerfDebug.recordFencePoll(FenceSource.BUFFER_BUILDER, 100, 120);
        GLSMPerfDebug.recordFencePoll(FenceSource.UNATTRIBUTED, 200, 260);
        assertEquals(3, timings.size());
        assertEquals(20, timings.getFirst().elapsedNanos());
        assertEquals("stream.fencePoll.bufferBuilder.measured", timings.getFirst().point().name());
        assertEquals(60, timings.getLast().elapsedNanos());
    }

    @Test
    void supplementalReportIncludesSourcesBytesAndQueuePeak() {
        GLSMPerfDebug.countBufferBuilder("particles", 7, 32);
        GLSMPerfDebug.countClientArrayUpload("direct", 96);
        GLSMPerfDebug.recordFenceReclaim(128);
        GLSMPerfDebug.recordFenceReclaim(384);
        GLSMPerfDebug.recordFenceQueueDepth(2);
        GLSMPerfDebug.recordFenceQueueDepth(5);
        GLSMPerfDebug.recordFenceQueueDepth(3);
        clock.addAndGet(2_000_000_000L);
        GLSMPerfDebug.pollCounters();
        String report = reports.getFirst();
        assertTrue(report.contains("particles/mode=7"), report);
        assertTrue(report.contains("clientArray.uploadBytes[direct]"), report);
        assertTrue(report.contains("count=512"), report);
        assertTrue(report.contains("queuePeak=5"), report);
        clock.addAndGet(2_000_000_000L);
        GLSMPerfDebug.pollCounters();
        assertEquals(1, reports.size());
    }

    @Test
    void reportsCountersWithIndependentBaselineAndResetsOnToggle() {
        DebugCounters.PBR_ANIM_UPDATES.add(6);
        DebugCounters.advanceReportBaseline();
        clock.addAndGet(2_000_000_000L);
        GLSMPerfDebug.pollCounters();
        assertTrue(reports.getFirst().contains("pbrAnimUpdates=6"));
        DebugCounters.PBR_ANIM_UPDATES.add(3);
        GLSMPerfDebugHooks.setConfiguredEnabled(false);
        GLSMPerfDebugHooks.setConfiguredEnabled(true);
        clock.addAndGet(2_000_000_000L);
        GLSMPerfDebug.pollCounters();
        assertEquals(1, reports.size());
    }

    @Test
    void threadMeasurementsMergeAndRetiredThreadsDoNotReplay() throws Exception {
        Thread worker = new Thread(() -> {
            for (int i = 0; i < 200; i++) {
                GLSMPerfDebug.count(GLSMPerfDebug.Source.DIRECT_EXTERNAL);
                GLSMPerfDebug.end(Stage.SHADOW_RENDER, GLSMPerfDebug.begin(Stage.SHADOW_RENDER));
            }
        });
        worker.start();
        worker.join();
        assertEquals(200, sampled(Stage.SHADOW_RENDER));
        clock.addAndGet(2_000_000_000L);
        GLSMPerfDebug.pollCounters();
        assertTrue(reports.getFirst().contains("thread=" + worker.threadId() + ",count=200"));
        clock.addAndGet(2_000_000_000L);
        GLSMPerfDebug.pollCounters();
        assertEquals(1, reports.size());
    }

    private long sampled(Stage stage) {
        return profiler.snapshot().totals().entrySet().stream()
            .filter(entry -> entry.getKey().name().equals(stage.label))
            .mapToLong(entry -> entry.getValue().sampled()).sum();
    }

    private void runUntilSampled(Stage stage, Runnable action) {
        while (sampled(stage) == 0) {
            assertFalse(Thread.currentThread().isInterrupted(), "Timed out waiting for a CPU sample");
            action.run();
            assertTrue(profiler.snapshot().threads().stream().allMatch(thread -> thread.depth() == 0));
        }
        assertEquals(1, sampled(stage));
    }

    private static final class EmptyTessellatorData implements ITessellatorData {
        private boolean drawing = true;
        private boolean reset;
        private RuntimeException readFailure;

        @Override
        public boolean isDrawing() {
            return this.drawing;
        }

        @Override
        public void setDrawing(boolean drawing) {
            this.drawing = drawing;
        }

        @Override
        public int getVertexCount() {
            return 0;
        }

        @Override
        public int[] getRawBuffer() {
            return new int[0];
        }

        @Override
        public int getRawBufferIndex() {
            if (readFailure != null) throw readFailure;
            return 7;
        }

        @Override
        public int getRawBufferSize() {
            return 0;
        }

        @Override
        public void setRawBufferSize(int size) {
            throw new AssertionError("Empty draw must not resize its raw buffer");
        }

        @Override
        public void setRawBuffer(int[] buffer) {
            throw new AssertionError("Empty draw must not replace its raw buffer");
        }

        @Override
        public int getDrawMode() {
            return GL11.GL_QUADS;
        }

        @Override
        public boolean hasTexture() {
            return false;
        }

        @Override
        public boolean hasColor() {
            return false;
        }

        @Override
        public boolean hasNormals() {
            return false;
        }

        @Override
        public boolean hasBrightness() {
            return false;
        }

        @Override
        public void angelica$reset() {
            this.reset = true;
        }
    }
}
