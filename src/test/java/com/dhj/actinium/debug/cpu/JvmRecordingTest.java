package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import com.gtnewhorizons.angelica.debugger.tools.JgdtBootstrap;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import jdk.jfr.consumer.RecordingFile;
import net.morphismmc.jgdt.jfr.JfrProfilerBackend;
import net.morphismmc.jgdt.profiler.Profiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class JvmRecordingTest {
    @TempDir Path directory;

    @Test
    void jgdtEventsSurviveSnapshotAndFinalRecordingExport() throws Exception {
        JgdtBootstrap.initialize();
        JfrProfilerBackend backend = new JfrProfilerBackend();
        assertTrue(backend.isAvailable());
        Profiler.registerBackend(backend);
        try (JvmRecording recording = JvmRecording.create()) {
            recording.start(16 * 1024 * 1024, Duration.ofSeconds(30));
            assertTrue(recording.isRecording());
            try (var scope = Profiler.zone("test.world")) {
                Profiler.plot("chunk.bytes", 123L);
            }
            try (JvmRecording.Snapshot snapshot = recording.snapshot()) {
                Path partial = directory.resolve("partial.jfr");
                snapshot.write(partial);
                var events = RecordingFile.readAllEvents(partial);
                assertTrue(events.stream().anyMatch(event -> event.getEventType().getName().equals("jgdt.Zone")
                    && event.getString("name").equals("test.world")));
                assertTrue(events.stream().anyMatch(event -> event.getEventType().getName().equals("jgdt.PlotLong")
                    && event.getLong("value") == 123));
                assertNotNull(snapshot.evidence(Long.MIN_VALUE, Long.MAX_VALUE));
            }
            assertTrue(recording.isRecording());
            Path complete = directory.resolve("complete.jfr");
            recording.stop(complete);
            assertFalse(recording.isRecording());
            assertTrue(Files.size(complete) > 0);
            assertFalse(RecordingFile.readAllEvents(complete).isEmpty());
        } finally {
            Profiler.unregisterBackend(backend);
        }
    }
}
