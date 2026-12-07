package com.gtnewhorizons.angelica.debugger.jfr;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.ServiceLoader;

/** Controls a user-owned JFR recording separately from JGDT's event producer. */
public interface JvmRecording extends AutoCloseable {
    /** Loads the Java 21 implementation only when recording is requested. */
    static JvmRecording create() {
        return ServiceLoader.load(JvmRecording.class, JvmRecording.class.getClassLoader()).findFirst()
            .orElseThrow(() -> new IllegalStateException("The DEBUG Java 21 JFR provider is missing"));
    }

    /** Starts bounded recording history using the JVM profile configuration and JGDT events. */
    void start(long maximumBytes, Duration history) throws IOException;

    /** Copies the current recording for a background export while collection continues. */
    Snapshot snapshot();

    /** Stops and saves the full retained recording history to the requested path. */
    void stop(Path destination) throws IOException;

    /** Reports whether this controller owns a running recording. */
    boolean isRecording();

    /** Releases the recording after exports have retained their snapshots. */
    @Override void close();

    /** Owns retained JFR chunks until the asynchronous exporter finishes. */
    interface Snapshot extends AutoCloseable {
        /** Reports retained chunk bytes for asynchronous export budgeting. */
        long retainedBytes();
        /** Writes standard JFR data readable by JDK Mission Control. */
        void write(Path destination) throws IOException;
        /** Extracts GC pauses, blocking intervals and sampled stacks overlapping the captured window. */
        List<Event> evidence(long startNanos, long endNanos) throws IOException;
        @Override void close();
    }

    /** Keeps measured JVM event times and their stack attribution separate from inferred causes. */
    record Event(String type, long startNanos, long durationNanos, String thread, List<String> stack) {
        public Event { stack = List.copyOf(stack); }
    }
}
