package com.dhj.actinium.debug.low;

import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.low.FrameEvidence;
import com.gtnewhorizons.angelica.debugger.low.FrameSample;
import com.gtnewhorizons.angelica.debugger.low.LowFrameCapture;
import com.gtnewhorizons.angelica.debugger.low.LowFrameReports;
import com.gtnewhorizons.angelica.debugger.low.LowFrameReportsImpl;
import com.gtnewhorizons.angelica.debugger.low.LowFrameSettings;
import com.gtnewhorizons.angelica.debugger.low.LowFrameStatistics;
import com.gtnewhorizons.angelica.debugger.log.DiagnosticLog;
import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class LowFrameReportsTest {
    @TempDir Path directory;

    @Test
    void writesReadableEvidenceEnvironmentAndCompleteUntruncatedLog() throws Exception {
        Path log = directory.resolve("session.log");
        String logText = "诊断日志 / диагностический журнал\n".repeat(20_000);
        Files.writeString(log, logText, StandardCharsets.UTF_8);
        FrameSample frame = new FrameSample(7, 1_000_000, 201_000_000, FrameSample.State.GAMEPLAY, 1);
        var statistics = LowFrameStatistics.of(List.of(frame));
        var capture = new LowFrameCapture(1, frame.endNanos(), frame.endNanos(), Set.of("single_frame_spike"), 1,
            true, statistics, statistics, new LowFrameSettings(100, 30, 150, 4, 1, 1, 1, 2, 0, 1, 10, 0),
            Map.of("shader", "中文 </script> русский"), List.of(new FrameEvidence(frame.endNanos(), 7, frame, 96)), 2, 1, 0);
        Path output = directory.resolve("reports");
        DiagnosticLog.Snapshot logSnapshot = new DiagnosticLog.Snapshot(log, Files.size(log));
        Files.writeString(log, "after capture\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        try (LowFrameReports reports = new LowFrameReportsImpl(output, () -> null, () -> logSnapshot)) {
            assertTrue(reports.submit(capture));
        }
        List<Path> files;
        try (var stream = Files.list(output)) { files = stream.toList(); }
        assertEquals(1, files.size());
        try (ZipFile zip = new ZipFile(files.getFirst().toFile(), StandardCharsets.UTF_8)) {
            assertEquals(logText, text(zip, "diagnostics.log"));
            var summary = new JsonParser().parse(text(zip, "summary.json")).getAsJsonObject();
            assertEquals(2, summary.get("evictedEvents").getAsInt());
            assertFalse(summary.get("jfrIncluded").getAsBoolean());
            assertFalse(summary.getAsJsonArray("missingEvidence").isEmpty());
            var evidence = new JsonParser().parse(text(zip, "evidence.json")).getAsJsonArray();
            assertEquals(7, evidence.get(0).getAsJsonObject().get("frameId").getAsLong());
            assertEquals("中文 </script> русский", new JsonParser().parse(text(zip, "environment.json"))
                .getAsJsonObject().get("shader").getAsString());
            String html = text(zip, "report.html");
            assertTrue(html.contains("const report={"));
            assertFalse(html.contains("中文 </script>"));
            assertNotNull(zip.getEntry("manifest.json"));
            assertNotNull(zip.getEntry("jvm-events.json"));
        }
    }

    private static String text(ZipFile zip, String name) throws Exception {
        assertNotNull(zip.getEntry(name));
        try (var input = zip.getInputStream(zip.getEntry(name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void exportsRemainingEvidenceAndErrorsWhenJfrWriteAndLogSnapshotFail() throws Exception {
        FrameSample frame = new FrameSample(7, 9_007_199_254_740_993L, 9_007_199_454_740_993L, FrameSample.State.GAMEPLAY, 1);
        var stats = LowFrameStatistics.of(List.of(frame));
        var capture = new LowFrameCapture(1, frame.endNanos(), frame.endNanos(), Set.of("single_frame_spike"), 1,
            true, stats, stats, new LowFrameSettings(100, 30, 150, 4, 1, 1, 1, 2, 0, 1, 10, 0),
            Map.of(), List.of(new FrameEvidence(frame.endNanos(), 7, frame, 96)), 0, 0, 0);
        AtomicInteger closed = new AtomicInteger();
        JvmRecording.Snapshot snapshot = new JvmRecording.Snapshot() {
            @Override public long retainedBytes() { return 1024; }
            @Override public void write(Path target) throws IOException { throw new IOException("write failure"); }
            @Override public List<JvmRecording.Event> evidence(long start, long end) { throw new AssertionError(); }
            @Override public void close() { closed.incrementAndGet(); }
        };
        try (LowFrameReports reports = new LowFrameReportsImpl(directory, () -> snapshot,
            () -> { throw new IllegalStateException("log failure"); })) {
            assertTrue(reports.submit(capture));
        }
        assertEquals(1, closed.get());
        Path artifact;
        try (var files = Files.list(directory)) { artifact = files.findFirst().orElseThrow(); }
        try (ZipFile zip = new ZipFile(artifact.toFile())) {
            var manifest = new JsonParser().parse(text(zip, "manifest.json")).getAsJsonObject();
            assertEquals(Set.of("logSnapshot", "jfrWrite"), manifest.getAsJsonObject("errors").keySet());
            assertNull(zip.getEntry("recording.jfr"));
            var record = new JsonParser().parse(text(zip, "evidence.json")).getAsJsonArray().get(0).getAsJsonObject();
            assertEquals(frame.startNanos(), record.getAsJsonObject("data").get("startNanos").getAsLong());
            String html = text(zip, "report.html");
            String embedded = html.substring(html.indexOf("const report=") + 13, html.indexOf(";", html.indexOf("const report=")));
            var embeddedRecord = new JsonParser().parse(embedded).getAsJsonObject().getAsJsonArray("evidence").get(0).getAsJsonObject();
            assertTrue(embeddedRecord.getAsJsonObject("data").getAsJsonPrimitive("startNanos").isString());
            assertEquals(frame.startNanos(), embeddedRecord.getAsJsonObject("data").get("startNanos").getAsLong());
        }
    }
}
