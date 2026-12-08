package net.coderbot.iris.debug.flight;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationOutcome;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationTrace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlFlightPresentationTest {
    @TempDir
    Path directory;

    @Test
    void retiringRecordingWaitsForAllQueuedRequestsAcrossReenable() throws Exception {
        AtomicBoolean enabled = new AtomicBoolean(true);
        GlFlightRecordingImpl recording = new GlFlightRecordingImpl(enabled::get, directory);
        recording.beginFrame(41);
        Path oldFile = files().getFirst();
        PresentationTrace skipped = recording.capture(41, 100, System.nanoTime(), false);
        PresentationTrace queued = recording.capture(41, 101, System.nanoTime(), false);
        recording.endFrame();

        enabled.set(false);
        recording.beginFrame(42);
        recording.endFrame();
        skipped.finish(PresentationOutcome.SKIPPED);
        assertFalse(GlFlightRecordingReader.read(oldFile).cleanClose());

        enabled.set(true);
        recording.beginFrame(43);
        try (var executor = Executors.newSingleThreadExecutor()) {
            executor.submit(() -> {
                queued.begin();
                try {
                    recording.gpuCommand(GpuCommandType.DRAW_ARRAYS, GpuCommandPhase.ISSUED, 7, 8, 9, 10);
                } finally {
                    queued.finish(PresentationOutcome.COMPLETED);
                }
            }).get();
        }
        recording.endFrame();
        recording.closeNormally();

        GlFlightTimeline oldTimeline = GlFlightRecordingReader.read(oldFile);
        assertTrue(oldTimeline.cleanClose());
        var command = oldTimeline.events().stream().filter(e -> e.kind() == GlFlightEventKind.GPU_COMMAND).findFirst().orElseThrow();
        assertEquals(41, command.frame());
        assertNotEquals(Thread.currentThread().threadId(), command.threadId());
        var outcomes = oldTimeline.events().stream()
            .filter(e -> e.kind() == GlFlightEventKind.PRESENTATION && e.phase() == GlFlightEventPhase.END)
            .map(e -> GlFlightPresentationAction.fromCode(e.argument1())).toList();
        assertEquals(List.of(GlFlightPresentationAction.SKIPPED, GlFlightPresentationAction.COMPLETED), outcomes);
        Path newFile = files().stream().filter(p -> !p.equals(oldFile)).findFirst().orElseThrow();
        assertTrue(GlFlightRecordingReader.read(newFile).events().stream()
            .filter(e -> e.kind() == GlFlightEventKind.FRAME).allMatch(e -> e.frame() == 43));
    }

    @Test
    void inlinePresentationRestoresTheNewFramesCommandContext() throws IOException {
        GlFlightRecordingImpl recording = new GlFlightRecordingImpl(() -> true, directory);
        recording.beginFrame(10);
        PresentationTrace trace = recording.capture(10, 1, System.nanoTime(), false);
        recording.endFrame();
        recording.beginFrame(11);
        trace.begin();
        recording.gpuCommand(GpuCommandType.DRAW_ARRAYS, GpuCommandPhase.ISSUED, 1, 2, 3, 4);
        trace.finish(PresentationOutcome.COMPLETED);
        recording.gpuCommand(GpuCommandType.DRAW_ARRAYS, GpuCommandPhase.ISSUED, 1, 2, 3, 4);
        recording.endFrame();
        recording.closeNormally();

        assertEquals(List.of(10L, 11L), GlFlightRecordingReader.read(files().getFirst()).events().stream()
            .filter(e -> e.kind() == GlFlightEventKind.GPU_COMMAND).map(GlFlightEvent::frame).toList());
    }

    @Test
    void loadingCancellationIsDecodedWithItsSubmissionAndOutcome() throws IOException {
        GlFlightRecordingImpl recording = new GlFlightRecordingImpl(() -> true, directory);
        recording.beginFrame(1);
        recording.endFrame();
        PresentationTrace trace = recording.capture(-2, 23, System.nanoTime(), true);
        recording.closeNormally();
        trace.finish(PresentationOutcome.CANCELLED);
        GlFlightTimeline timeline = GlFlightRecordingReader.read(files().getFirst());
        assertTrue(timeline.cleanClose());
        StringWriter output = new StringWriter();
        GlFlightRecordingDecoder.writeJson(timeline, output);
        var events = new JsonParser().parse(output.toString()).getAsJsonObject().getAsJsonArray("events");
        JsonObject presentation = events.get(events.size() - 2).getAsJsonObject().getAsJsonObject("presentation");
        assertEquals("CANCELLED", presentation.get("action").getAsString());
        assertTrue(presentation.get("loading").getAsBoolean());
        assertEquals(23L, presentation.get("submissionId").getAsLong());
    }

    private List<Path> files() throws IOException {
        try (var entries = Files.list(directory)) {
            return entries.filter(p -> p.toString().endsWith(".bin")).toList();
        }
    }
}
