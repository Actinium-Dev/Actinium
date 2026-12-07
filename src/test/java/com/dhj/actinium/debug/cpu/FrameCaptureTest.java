package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.capture.FrameCapture;
import com.gtnewhorizons.angelica.debugger.capture.FrameCaptureImpl;
import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.morphismmc.jgdt.renderdoc.ApiVersion;
import net.morphismmc.jgdt.renderdoc.CaptureInfo;
import net.morphismmc.jgdt.renderdoc.RenderDoc;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FrameCaptureTest {
    @TempDir Path directory;

    @Test void disabledStartupNeverLoadsNativeOrCreatesFiles() {
        Path output = directory.resolve("captures");
        try (FrameCapture capture = new FrameCaptureImpl(output, path -> {
            throw new AssertionError("Unselected native load");
        }, () -> { throw new AssertionError("Unselected layer"); }, System::nanoTime)) {
            capture.initialize(false, "", false);
            assertFalse(capture.request());
            capture.beginFrame(1);
            assertFalse(Files.exists(output));
            assertEquals(ToolStatus.State.DISABLED, capture.status().state());
        }
    }

    @Test void captureWaitsForBoundaryAndTracksTheResultWithoutDuplicateRequests() {
        RenderDoc tool = mock(RenderDoc.class, withSettings().mockMaker(MockMakers.PROXY));
        when(tool.isAvailable()).thenReturn(true);
        when(tool.getApiVersion()).thenReturn(new ApiVersion(1, 6, 0));
        AtomicLong clock = new AtomicLong();
        try (FrameCapture capture = new FrameCaptureImpl(directory, path -> tool, () -> true, clock::get)) {
            capture.initialize(true, "native", true);
            assertTrue(capture.request());
            assertFalse(capture.request());
            verify(tool, never()).triggerCapture();
            capture.beginFrame(42);
            verify(tool).triggerCapture();
            assertFalse(capture.request());
            Path result = directory.resolve("frame.rdc");
            when(tool.getNumCaptures()).thenReturn(1);
            when(tool.getCapture(0)).thenReturn(Optional.of(new CaptureInfo(result.toString(), 1234)));
            capture.beginFrame(43);
            assertEquals(result, capture.latest());
            assertTrue(capture.request());
            capture.beginFrame(44);
            clock.set(31_000_000_000L);
            capture.beginFrame(45);
            assertEquals(ToolStatus.State.FAILED, capture.status().state());
            assertFalse(capture.request());
        }
    }

    @Test void layerActivationFailurePreventsCaptureRequests() {
        RenderDoc tool = mock(RenderDoc.class, withSettings().mockMaker(MockMakers.PROXY));
        when(tool.isAvailable()).thenReturn(true);
        try (FrameCapture capture = new FrameCaptureImpl(directory, path -> tool, () -> false, System::nanoTime)) {
            capture.initialize(true, "native", true);
            assertEquals(ToolStatus.State.FAILED, capture.status().state());
            assertFalse(capture.request());
            capture.beginFrame(1);
            verify(tool, never()).triggerCapture();
        }
    }
}
