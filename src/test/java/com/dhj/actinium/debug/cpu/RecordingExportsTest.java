package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExports;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExportsImpl;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class RecordingExportsTest {
    @TempDir Path directory;

    @Test
    void defaultDisabledCreatesNoRecordingOrFiles() {
        AtomicInteger created = new AtomicInteger();
        try (RecordingExports exports = new RecordingExportsImpl(directory, () -> {
            created.incrementAndGet();
            return new Recording();
        })) {
            exports.configure(false, 16_000_000, Duration.ofSeconds(30));
            assertNull(exports.snapshot());
        }
        assertEquals(0, created.get());
    }

    @Test
    void unchangedChoicesDoNotRestartAndAcceptedExportsFinishBeforeClose() throws Exception {
        AtomicInteger created = new AtomicInteger();
        Recording recording = new Recording();
        try (RecordingExports exports = new RecordingExportsImpl(directory, () -> {
            created.incrementAndGet();
            return recording;
        })) {
            for (int i = 0; i < 100; i++) exports.configure(true, 16_000_000, Duration.ofSeconds(30));
            exports.export();
            exports.configure(false, 16_000_000, Duration.ofSeconds(30));
        }
        assertEquals(1, created.get());
        assertEquals(1, recording.starts);
        assertEquals(1, recording.stops);
        assertEquals(1, recording.releasedSnapshots);
        assertFalse(recording.running);
        try (var files = Files.list(directory)) {
            assertEquals(List.of("snapshot", "stopped"), files.map(path -> {
                try { return Files.readString(path); }
                catch (IOException failure) { throw new AssertionError(failure); }
            }).sorted().toList());
        }
    }

    private static final class Recording implements JvmRecording {
        boolean running;
        int starts, stops, releasedSnapshots;
        @Override public void start(long bytes, Duration age) { running = true; starts++; }
        @Override public Snapshot snapshot() {
            return new Snapshot() {
                @Override public long retainedBytes() { return 0; }
                @Override public void write(Path path) throws IOException { Files.writeString(path, "snapshot"); }
                @Override public List<Event> evidence(long start, long end) { return List.of(); }
                @Override public void close() { releasedSnapshots++; }
            };
        }
        @Override public void stop(Path path) throws IOException { Files.writeString(path, "stopped"); stops++; running = false; }
        @Override public boolean isRecording() { return running; }
        @Override public void close() { running = false; }
    }
}
