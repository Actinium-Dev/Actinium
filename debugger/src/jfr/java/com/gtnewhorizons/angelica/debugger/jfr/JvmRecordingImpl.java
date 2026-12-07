package com.gtnewhorizons.angelica.debugger.jfr;

import java.io.IOException;
import java.nio.file.Path;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import jdk.jfr.RecordingState;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/** Uses JDK recording and parsing while JGDT supplies the game profiling events. */
public final class JvmRecordingImpl implements JvmRecording {
    private Recording recording;
    private long anchorNanos;
    private Instant anchorInstant;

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
            anchorNanos = System.nanoTime();
            anchorInstant = Instant.now();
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
        return new RetainedSnapshot(recording.copy(true), anchorNanos, anchorInstant);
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
        private static final Set<String> TYPES = Set.of("jdk.GCPhasePause", "jdk.JavaMonitorEnter",
            "jdk.ThreadPark", "jdk.ExecutionSample", "jdk.NativeMethodSample", "jdk.Compilation");
        private final Recording copy;
        private final long anchorNanos;
        private final Instant anchorInstant;
        private Path file;

        RetainedSnapshot(Recording copy, long anchorNanos, Instant anchorInstant) {
            this.copy = copy;
            this.anchorNanos = anchorNanos;
            this.anchorInstant = anchorInstant;
        }

        @Override
        public void write(Path destination) throws IOException {
            copy.dump(destination);
            file = destination;
        }

        @Override public long retainedBytes() { return copy.getSize(); }

        @Override
        public List<Event> evidence(long startNanos, long endNanos) throws IOException {
            if (file == null) throw new IllegalStateException("Write the retained recording before reading evidence");
            List<Event> result = new ArrayList<>();
            try (RecordingFile input = new RecordingFile(file)) {
                while (input.hasMoreEvents()) {
                    RecordedEvent event = input.readEvent();
                    String type = event.getEventType().getName();
                    if (!TYPES.contains(type)) continue;
                    long start = anchorNanos + Duration.between(anchorInstant, event.getStartTime()).toNanos();
                    long duration = event.getDuration().toNanos();
                    if (start > endNanos || start + duration < startNanos) continue;
                    List<String> stack = new ArrayList<>();
                    if (event.getStackTrace() != null) {
                        for (RecordedFrame frame : event.getStackTrace().getFrames()) {
                            stack.add(frame.getMethod().getType().getName() + "." + frame.getMethod().getName()
                                + ":" + frame.getLineNumber());
                        }
                    }
                    RecordedThread recordedThread = event.hasField("sampledThread")
                        ? event.getThread("sampledThread") : event.getThread();
                    String thread = recordedThread == null ? "" : recordedThread.getJavaName();
                    result.add(new Event(type, start, duration, thread, stack));
                }
            }
            return List.copyOf(result);
        }

        @Override public void close() { copy.close(); }
    }
}
