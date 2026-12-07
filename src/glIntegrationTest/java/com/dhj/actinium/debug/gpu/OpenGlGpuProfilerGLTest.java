package com.dhj.actinium.debug.gpu;

import com.gtnewhorizons.angelica.debugger.gpu.BackendGpuQueryAccessImpl;
import com.gtnewhorizons.angelica.debugger.gpu.GpuQueryAccess;
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimingSink;
import com.gtnewhorizons.angelica.debugger.gpu.OpenGlGpuProfilerImpl;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.profiling.GpuProfiler;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.*;

class OpenGlGpuProfilerGLTest extends GLStateManagerIntegrationFixture {
    @Test void readsDriverTimestampsAndDrainsQueriesAfterDisablingCollection() {
        Object identity = new Object();
        GLStateManager.bindDisplayContext(identity, context);
        GpuQueryAccess queries = new BackendGpuQueryAccessImpl();
        AtomicBoolean enabled = new AtomicBoolean(true);
        List<GpuTiming> results = new ArrayList<>();
        GpuProfiler profiler = new OpenGlGpuProfilerImpl.Builder(queries, enabled::get, new GpuTimingSink() {
            @Override public void accept(GpuTiming timing) { results.add(timing); }
            @Override public void flush(boolean force) {}
        }).build();
        try {
            long calibrated = queries.currentTimestamp();
            long token = profiler.begin(42, GpuStage.FRAME_RENDER);
            assertNotEquals(0, token);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            enabled.set(false);
            profiler.end(token);
            GL11.glFlush();
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (results.isEmpty() && System.nanoTime() < deadline) {
                profiler.poll();
                LockSupport.parkNanos(100_000L);
            }
            assertEquals(1, results.size());
            GpuTiming result = results.getFirst();
            assertEquals(GpuTiming.Outcome.COMPLETED, result.outcome());
            assertEquals(42, result.frameId());
            assertTrue(result.gpuStartNanos() >= calibrated);
            assertTrue(result.gpuNanos() >= 0);
            assertEquals(0, profiler.status().pending());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            try { profiler.closeCurrentContext(); }
            finally { GLStateManager.retireDisplayContext(identity); }
        }
    }
}
