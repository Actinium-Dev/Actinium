package com.gtnewhorizons.angelica.debugger.benchmark;

import java.io.IOException;
import java.nio.file.Path;

/** Owns benchmark timing and raw frame samples independently of the game lifecycle. */
public interface BenchmarkSession {
    /** Identifies the action the host must perform after a rendered frame. */
    enum Step {
        /** Wait for the host to provide a loaded world and camera. */
        WAITING_FOR_WORLD,
        /** Allow rendering and resource loading to settle. */
        WARMING_UP,
        /** Ask the host for a screenshot before sampling. */
        SAVE_SCREENSHOT,
        /** Wait for screenshot completion before establishing the sample baseline. */
        WAITING_FOR_SAMPLE_FRAME,
        /** Establish the first frame boundary after the screenshot. */
        SAMPLE_STARTED,
        /** Record another interval between rendered frames. */
        SAMPLE_RUNNING,
        /** Freeze the sample at the first frame boundary reaching the duration. */
        SAMPLE_FINISHED
    }

    /** Creates a session with non-negative warmup and a positive sampling duration. */
    static BenchmarkSession create(int warmupSeconds, int durationSeconds) {
        return new BenchmarkSessionImpl(warmupSeconds, durationSeconds);
    }

    /** Advances timing using a monotonic clock, including the interval that ends sampling. */
    Step onRenderEnd(long nowNanos, boolean worldReady);

    /** Acknowledges the requested screenshot so the following frame can begin sampling. */
    void markScreenshotComplete();

    /** Returns the number of recorded frame intervals. */
    long sampleCount();

    /** Returns a raw frame interval by its zero-based index. */
    long frameTimeNanos(long index);

    /** Returns sampling time, frozen at the last collected interval after completion. */
    double elapsedSeconds(long nowNanos);

    /** Writes a completed sample to a new UTF-8 CSV without replacing an existing file. */
    Path writeCsv(Path outputDirectory) throws IOException;
}
