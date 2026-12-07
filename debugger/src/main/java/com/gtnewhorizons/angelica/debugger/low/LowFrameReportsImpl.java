package com.gtnewhorizons.angelica.debugger.low;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.LongSerializationPolicy;
import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import com.gtnewhorizons.angelica.debugger.log.DiagnosticLog;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Writes complete offline diagnostic packages on one worker, with byte-budgeted accepted snapshots. */
public final class LowFrameReportsImpl implements LowFrameReports {
    private static final Logger LOGGER = LogManager.getLogger("Actinium low-frame reports");
    private static final Gson JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();
    private static final Gson HTML_JSON = new GsonBuilder().serializeNulls()
        .setLongSerializationPolicy(LongSerializationPolicy.STRING).create();
    private final Path directory;
    private final Supplier<JvmRecording.Snapshot> recordings;
    private final Supplier<DiagnosticLog.Snapshot> logs;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "Actinium diagnostic export");
        thread.setDaemon(true);
        return thread;
    });
    private long queuedBytes;
    private boolean closed;

    public LowFrameReportsImpl(Path directory, Supplier<JvmRecording.Snapshot> recordings,
                               Supplier<DiagnosticLog.Snapshot> logs) {
        this.directory = directory;
        this.recordings = recordings;
        this.logs = logs;
    }

    @Override
    public synchronized boolean submit(LowFrameCapture capture) {
        if (closed) throw new IllegalStateException("Report writer is closed");
        Map<String, String> errors = new LinkedHashMap<>();
        JvmRecording.Snapshot snapshot = null;
        try {
            snapshot = recordings.get();
        } catch (RuntimeException failure) {
            errors.put("jfrSnapshot", failure.toString());
            LOGGER.error("Could not retain the JFR snapshot for session {}", capture.sessionId(), failure);
        }
        long bytes = 1024 + capture.evidence().stream().mapToLong(FrameEvidence::estimatedBytes).sum()
            + (snapshot == null ? 0 : snapshot.retainedBytes());
        if (queuedBytes != 0 && queuedBytes + bytes > capture.settings().historyBytes()) {
            if (snapshot != null) snapshot.close();
            LOGGER.warn("Rejected low-frame report: session={} trigger={} queuedBytes={} reportBytes={}",
                capture.sessionId(), capture.triggerNanos(), queuedBytes, bytes);
            return false;
        }
        DiagnosticLog.Snapshot log = null;
        try {
            log = logs.get();
        } catch (RuntimeException failure) {
            errors.put("logSnapshot", failure.toString());
            LOGGER.error("Diagnostic log snapshot failed: session={}", capture.sessionId(), failure);
        }
        JvmRecording.Snapshot retained = snapshot;
        DiagnosticLog.Snapshot retainedLog = log;
        queuedBytes += bytes;
        try { writer.execute(() -> {
            try {
                export(capture, retained, retainedLog, errors);
            } catch (IOException | RuntimeException failure) {
                LOGGER.error("Could not export low-frame report for session {}", capture.sessionId(), failure);
            } finally {
                try { if (retained != null) retained.close(); }
                finally { synchronized (this) { queuedBytes -= bytes; } }
            }
        }); } catch (RuntimeException failure) {
            queuedBytes -= bytes;
            if (retained != null) retained.close();
            LOGGER.error("Report scheduling failed: session={}", capture.sessionId(), failure);
            return false;
        }
        return true;
    }

    private void export(LowFrameCapture capture, JvmRecording.Snapshot snapshot, DiagnosticLog.Snapshot log,
                        Map<String, String> errors) throws IOException {
        Files.createDirectories(directory);
        String name = "low-" + Instant.now().toEpochMilli() + "-" + capture.sessionId() + "-" + capture.triggerNanos();
        Path temporary = Files.createTempFile(directory, name, ".partial");
        Path recording = null;
        List<JvmRecording.Event> jvm = List.of();
        try {
            if (snapshot != null) {
                recording = Files.createTempFile(directory, name, ".jfr");
                try {
                    snapshot.write(recording);
                } catch (IOException | RuntimeException failure) {
                    LOGGER.error("Report JFR write failed: session={}", capture.sessionId(), failure);
                    errors.put("jfrWrite", failure.toString());
                    Files.deleteIfExists(recording);
                    recording = null;
                }
                if (recording != null) {
                    try {
                        jvm = snapshot.evidence(capture.triggerNanos() - capture.settings().beforeSeconds() * 1_000_000_000L,
                            capture.endNanos());
                    } catch (IOException | RuntimeException failure) {
                        LOGGER.error("Report JFR analysis failed: session={}", capture.sessionId(), failure);
                        errors.put("jfrAnalysis", failure.toString());
                    }
                }
            }
            Map<String, Object> summary = LowFrameAnalysis.analyze(capture, recording != null, jvm);
            List<Map<String, Object>> evidence = new ArrayList<>();
            for (FrameEvidence item : capture.evidence()) {
                evidence.add(Map.of("arrivedNanos", item.arrivedNanos(), "frameId", item.frameId(),
                    "type", item.value().getClass().getSimpleName(), "data", item.value()));
            }
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("summary", summary);
            report.put("environment", capture.environment());
            report.put("evidence", evidence);
            report.put("jvmEvents", jvm);
            report.put("errors", errors);
            List<String> files = new ArrayList<>(List.of("report.html", "summary.json", "evidence.json",
                "environment.json", "jvm-events.json", "manifest.json"));
            if (recording != null) files.add("recording.jfr");
            if (log != null) files.add("diagnostics.log");
            report.put("files", files);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary), StandardCharsets.UTF_8)) {
                json(zip, "summary.json", summary);
                json(zip, "environment.json", capture.environment());
                json(zip, "evidence.json", evidence);
                json(zip, "jvm-events.json", jvm);
                json(zip, "manifest.json", Map.of("files", files, "diagnosticLogIncluded", log != null,
                    "diagnosticLogBytes", log == null ? 0 : log.bytes(), "errors", errors));
                String template;
                try (InputStream input = LowFrameReportsImpl.class.getResourceAsStream("/debugger/report.html")) {
                    if (input == null) throw new IOException("Missing offline report template");
                    template = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                }
                entry(zip, "report.html", template.replace("/*REPORT_DATA*/null", HTML_JSON.toJson(report)).getBytes(StandardCharsets.UTF_8));
                if (recording != null) file(zip, "recording.jfr", recording);
                if (log != null) log(zip, log);
            }
            Path destination = directory.resolve(name + ".zip");
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            retainBudget(destination, capture.settings().diskBytes());
            LOGGER.info("Exported low-frame report: {}", destination.toAbsolutePath());
        } finally {
            Files.deleteIfExists(temporary);
            if (recording != null) Files.deleteIfExists(recording);
        }
    }

    private void retainBudget(Path latest, long budget) throws IOException {
        List<Path> reports;
        try (var paths = Files.list(directory)) {
            reports = paths.filter(path -> path.getFileName().toString().startsWith("low-")
                && path.getFileName().toString().endsWith(".zip")).sorted(Comparator.comparing(Path::toString)).toList();
        }
        long total = 0;
        for (Path path : reports) total += Files.size(path);
        for (Path path : reports) {
            if (total <= budget) break;
            if (path.equals(latest)) continue;
            long length = Files.size(path);
            Files.delete(path);
            total -= length;
            LOGGER.info("Report removed: reason=disk_budget path={}", path);
        }
        if (total > budget) LOGGER.warn("Report storage over budget: bytes={} budget={}", total, budget);
    }

    private static void json(ZipOutputStream zip, String name, Object value) throws IOException {
        entry(zip, name, JSON.toJson(value).getBytes(StandardCharsets.UTF_8));
    }

    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void file(ZipOutputStream zip, String name, Path file) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    private static void log(ZipOutputStream zip, DiagnosticLog.Snapshot snapshot) throws IOException {
        zip.putNextEntry(new ZipEntry("diagnostics.log"));
        try (InputStream input = Files.newInputStream(snapshot.path())) {
            byte[] buffer = new byte[65536];
            long remaining = snapshot.bytes();
            while (remaining > 0) {
                int length = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (length < 0) throw new EOFException("Diagnostic log shortened: " + snapshot.path());
                zip.write(buffer, 0, length);
                remaining -= length;
            }
        }
        zip.closeEntry();
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            writer.shutdown();
        }
        boolean interrupted = false;
        while (!writer.isTerminated()) {
            try {
                writer.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                interrupted = true;
                LOGGER.warn("Report drain interrupted", failure);
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
