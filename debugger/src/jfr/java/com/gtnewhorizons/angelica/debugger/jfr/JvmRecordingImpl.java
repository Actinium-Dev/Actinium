package com.gtnewhorizons.angelica.debugger.jfr;

import java.io.IOException;
import java.nio.file.Path;
import java.text.ParseException;
import java.time.Duration;
import java.util.List;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import jdk.jfr.RecordingState;

/** Uses JDK recordings and snapshots while JGDT supplies the game profiling events. */
public final class JvmRecordingImpl implements JvmRecording {
    private Recording recording;

    @Override
    public synchronized void start(long maximumBytes, Duration history) throws IOException {
        if (recording != null) throw new IllegalStateException("Recording already started");
        if (maximumBytes <= 0 || history.isNegative() || history.isZero()) {
            throw new IllegalArgumentException("Recording history must be positive");
        }
        Configuration configuration;
        try {
            configuration = Configuration.getConfiguration("profile");
        } catch (ParseException failure) {
            throw new IOException("Cannot parse the JVM profile recording configuration", failure);
        }
        Recording next = new Recording(configuration);
        try {
            next.setName("Actinium debugger");
            next.setMaxSize(maximumBytes);
            next.setMaxAge(history);
            next.setToDisk(true);
            for (String type : List.of("Zone", "Mark", "Frame", "PlotDouble", "PlotLong")) {
                next.enable("jgdt." + type).withThreshold(Duration.ZERO);
            }
            next.enable("jdk.GCPhasePause").withThreshold(Duration.ZERO);
            next.enable("jdk.JavaMonitorEnter").withThreshold(Duration.ofMillis(1)).withStackTrace();
            next.enable("jdk.ThreadPark").withThreshold(Duration.ofMillis(1)).withStackTrace();
            next.start();
            recording = next;
        } catch (RuntimeException | Error failure) {
            next.close();
            throw failure;
        }
    }

    @Override
    public synchronized Snapshot snapshot() {
        if (!isRecording()) throw new IllegalStateException("No active recording");
        return new RetainedSnapshot(recording.copy(true));
    }

    @Override
    public synchronized void stop(Path destination) throws IOException {
        if (!isRecording()) throw new IllegalStateException("No active recording");
        recording.stop();
        try {
            recording.dump(destination);
        } finally {
            close();
        }
    }

    @Override
    public synchronized boolean isRecording() {
        return recording != null && recording.getState() == RecordingState.RUNNING;
    }

    @Override
    public synchronized void close() {
        if (recording != null) {
            recording.close();
            recording = null;
        }
    }

    private static final class RetainedSnapshot implements Snapshot {
        private final Recording copy;

        RetainedSnapshot(Recording copy) {
            this.copy = copy;
        }

        @Override
        public void write(Path destination) throws IOException {
            copy.dump(destination);
        }

        @Override public void close() { copy.close(); }
    }
}
