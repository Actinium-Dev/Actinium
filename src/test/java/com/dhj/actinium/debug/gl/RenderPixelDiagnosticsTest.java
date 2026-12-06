package com.dhj.actinium.debug.gl;

import com.gtnewhorizons.angelica.debugger.gl.PixelReaderImpl;
import com.gtnewhorizons.angelica.debugger.gl.RenderPixelDiagnosticsImpl;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics.Target;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics.Targets;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.MainFramebuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class RenderPixelDiagnosticsTest {
    private final PixelTestAccess gl = new PixelTestAccess();
    private final PixelTestAccess.Output output = new PixelTestAccess.Output();
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicBoolean clouds = new AtomicBoolean(true);
    private final AtomicLong clock = new AtomicLong(Long.MAX_VALUE - 500_000_000L);
    private final RenderPixelDiagnostics diagnostics = new RenderPixelDiagnosticsImpl(gl,
        new PixelReaderImpl(gl, output), enabled::get, clouds::get,
        () -> new MainFramebuffer(4, 21, 100, 80, 200, 160), output, clock::get);
    private final Map<Integer, Integer> originalPack = new HashMap<>(gl.pack);

    @Test
    void disabledProbesSkipGlQueriesAndHostMetadata() {
        enabled.set(false);
        clouds.set(false);
        diagnostics.logWhiteScreenProbe("white");
        diagnostics.logCurrentFramebufferSamples("frame", 3);
        diagnostics.logFullscreenSamplerSamples("composite", "source", 7, false, false);
        diagnostics.logCompositeChainPixels("stage", "source", null);
        diagnostics.logCompositeDepthPixels("stage", "source", null, 0, 0);
        diagnostics.logCloudControlPixels("stage", "source", null);
        diagnostics.logCloudTerrainChainPixels("stage", "source", null, 0, 0);
        diagnostics.logFramebufferOutputState("output", 21, 1, 1, 1, 1, 1, 1, false);
        assertEquals(0, gl.calls);
        assertTrue(output.events.isEmpty());
    }

    @Test
    void whiteProbeSamplesInsideOffsetViewportAndContinuesAcrossClockWraparound() {
        diagnostics.logWhiteScreenProbe("white");
        assertEquals(5, gl.reads.size());
        assertEquals(60, gl.reads.getFirst().x());
        assertEquals(60, gl.reads.getFirst().y());
        assertEquals(35, gl.reads.get(1).x());
        assertEquals(40, gl.reads.get(1).y());
        assertTrue(output.events.getLast().formatted().contains("white=true solid=true"));
        int calls = gl.calls;
        diagnostics.logWhiteScreenProbe("white");
        assertEquals(calls, gl.calls);
        for (int i = 0; i < 100; i++) {
            clock.addAndGet(1_000_000_000L);
            diagnostics.logWhiteScreenProbe("white");
        }
        assertEquals(101, output.events.size());
        assertEquals(101L, output.events.getLast().arguments()[1]);
        assertRestored();
    }

    @Test
    void nestedPhasesRestoreTheirCountersAndUnphasedCallsDoNotRead() {
        diagnostics.logCurrentFramebufferSamples("frame", 2);
        assertEquals(0, gl.calls);
        diagnostics.beginFramebufferSamplePhase("world");
        diagnostics.logCurrentFramebufferSamples("frame", 2);
        String previous = diagnostics.replaceFramebufferSamplePhase("shadow");
        diagnostics.logCurrentFramebufferSamples("frame", 1);
        diagnostics.restoreFramebufferSamplePhase(previous);
        diagnostics.logCurrentFramebufferSamples("frame", 1);
        diagnostics.endFramebufferSamplePhase();
        int calls = gl.calls;
        diagnostics.logCurrentFramebufferSamples("frame", 1);
        assertEquals(calls, gl.calls);
        assertEquals(3, output.events.size());
        assertEquals(1L, output.events.get(0).arguments()[1]);
        assertEquals(1L, output.events.get(1).arguments()[1]);
        assertEquals(2L, output.events.get(2).arguments()[1]);
        assertEquals(20, gl.reads.size());
        assertRestored();
    }

    @Test
    void exactlyFifteenTargetsAllowCompositeIndexFourteenAndKeepRepeats() {
        Targets targets = targets(Map.of(3, color(), 5, color(), 7, color(), 14, color()));
        for (int i = 0; i < 20; i++) diagnostics.logCompositeChainPixels("stage", "source", targets);
        assertEquals(20, output.events.size());
        assertEquals(20L, output.events.getLast().arguments()[1]);
        assertEquals(20 * 8 * 4, gl.reads.size());
        assertTrue(output.events.getLast().formatted().contains("colortex14.alt"));
        assertRestored();
    }

    @Test
    void missingCloudHistoryDoesNotAttemptDepthOrColorReads() {
        diagnostics.logCloudTerrainChainPixels("FINAL", "final", targets(Map.of()), 22, 22);
        assertEquals(0, gl.calls);
        assertTrue(gl.reads.isEmpty());
        assertTrue(output.events.isEmpty());
        assertRestored();
    }

    @Test
    void distantDepthIsReadUsingDepthFormatAndCurrentPixelsUseReadFramebuffer() {
        diagnostics.logCompositeDepthPixels("composite", "source", targets(Map.of(12, color())), 22, 22);
        assertEquals(8, gl.reads.stream().filter(read -> read.format() == GL11.GL_DEPTH_COMPONENT).count());
        gl.reads.clear();
        diagnostics.logCloudTerrainChainPixels("FINAL", "final", targets(Map.of(3, color())), 22, 22);
        assertEquals(14, gl.reads.stream().filter(read -> read.framebuffer() == 4).count());
        assertTrue(output.events.getLast().formatted().contains("fbo@(60,40)="));
        assertTrue(output.events.getLast().formatted().contains("depthtex0"));
        assertRestored();
    }

    @Test
    void readFailuresAreLoggedOnEveryAttemptAndCleanupCompletes() {
        gl.readFailure = new IllegalStateException("read failed");
        Targets targets = targets(Map.of(3, color(), 5, color(), 7, color(), 14, color()));
        diagnostics.logCompositeChainPixels("stage", "source", targets);
        diagnostics.logCompositeChainPixels("stage", "source", targets);
        assertEquals(2, output.events.size());
        for (var event : output.events) {
            assertEquals(Level.ERROR, event.level());
            assertSame(gl.readFailure, event.failure());
        }
        assertRestored();
    }

    @Test
    void hostTargetMapIsCopiedBeforeSampling() {
        Map<Integer, Target> colors = new HashMap<>(Map.of(3, color(), 5, color(), 7, color(), 14, color()));
        Targets snapshot = targets(colors);
        colors.clear();
        diagnostics.logCompositeChainPixels("stage", "source", snapshot);
        assertEquals(1, output.events.size());
        assertFalse(gl.reads.isEmpty());
        assertRestored();
    }

    private Target color() { return new Target(21, 21, 32, 16); }
    private Targets targets(Map<Integer, Target> colors) { return new Targets(15, colors, 22, 22, true, true); }
    private void assertRestored() {
        assertEquals(4, gl.readFramebuffer);
        assertEquals(9, gl.drawFramebuffer);
        assertEquals(6, gl.texture);
        assertEquals(12, gl.packBuffer);
        assertEquals(originalPack, gl.pack);
        assertEquals(gl.created, gl.deleted);
        assertTrue(gl.liveFramebuffers.isEmpty());
    }
}
