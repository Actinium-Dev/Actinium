package com.gtnewhorizons.angelica.debugger.jfr;

import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Serializes JFR creation and exports while retaining snapshots through the JDK recording API. */
public final class RecordingExportsImpl implements RecordingExports {
    private static final Logger LOGGER = LogManager.getLogger("Actinium JFR");
    private final Path directory;
    private final Supplier<JvmRecording> factory;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "Actinium JFR export");
        thread.setDaemon(true);
        return thread;
    });
    private volatile JvmRecording active;
    private volatile ToolStatus status = new ToolStatus(ToolStatus.State.DISABLED, "");
    private boolean requested, closed;
    private long bytes;
    private Duration age;

    public RecordingExportsImpl(Path directory) { this(directory, JvmRecording::create); }

    public RecordingExportsImpl(Path directory, Supplier<JvmRecording> factory) {
        this.directory = directory;
        this.factory = factory;
    }

    @Override
    public synchronized void configure(boolean enabled, long maximumBytes, Duration history) {
        if (closed) throw new IllegalStateException("JFR exports closed");
        if (requested == enabled && (!enabled || bytes == maximumBytes && history.equals(age))) return;
        requested = enabled;
        bytes = maximumBytes;
        age = history;
        writer.execute(() -> {
            try {
                stopActive();
                if (enabled) {
                    JvmRecording recording = factory.get();
                    try {
                        recording.start(maximumBytes, history);
                        active = recording;
                    } catch (IOException | RuntimeException | LinkageError failure) {
                        recording.close();
                        throw failure;
                    }
                    status = new ToolStatus(ToolStatus.State.ACTIVE, "");
                    LOGGER.info("JFR state=ACTIVE bytes={} history={}", maximumBytes, history);
                } else {
                    status = new ToolStatus(ToolStatus.State.DISABLED, "");
                }
            } catch (IOException | RuntimeException | LinkageError failure) {
                failed(failure);
            }
        });
    }

    @Override
    public JvmRecording.Snapshot snapshot() {
        JvmRecording recording = active;
        if (recording == null) return null;
        synchronized (recording) {
            return recording.isRecording() ? recording.snapshot() : null;
        }
    }

    @Override
    public synchronized void export() {
        if (closed) throw new IllegalStateException("JFR exports closed");
        writer.execute(() -> {
            try (JvmRecording.Snapshot retained = snapshot()) {
                if (retained == null) {
                    LOGGER.warn("JFR export unavailable: state={}", status.state());
                    return;
                }
                Path destination = destination();
                retained.write(destination);
                LOGGER.info("JFR exported: {}", destination.toAbsolutePath());
            } catch (IOException | RuntimeException failure) {
                failed(failure);
            }
        });
    }

    private Path destination() throws IOException {
        Files.createDirectories(directory);
        return Files.createTempFile(directory, "recording-", ".jfr");
    }

    private void stopActive() throws IOException {
        JvmRecording recording = active;
        if (recording == null) return;
        active = null;
        try (recording) {
            Path destination = destination();
            recording.stop(destination);
            LOGGER.info("JFR stopped: {}", destination.toAbsolutePath());
        }
    }

    private void failed(Throwable failure) {
        status = new ToolStatus(ToolStatus.State.FAILED, failure.toString());
        LOGGER.error("JFR operation failed", failure);
    }

    @Override public ToolStatus status() { return status; }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            configure(false, 0, Duration.ZERO);
            closed = true;
            writer.shutdown();
        }
        boolean interrupted = false;
        while (!writer.isTerminated()) {
            try { writer.awaitTermination(1, TimeUnit.SECONDS); }
            catch (InterruptedException failure) {
                interrupted = true;
                LOGGER.warn("JFR drain interrupted", failure);
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
