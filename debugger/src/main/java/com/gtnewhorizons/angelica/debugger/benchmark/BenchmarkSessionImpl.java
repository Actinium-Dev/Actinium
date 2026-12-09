package com.gtnewhorizons.angelica.debugger.benchmark;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

final class BenchmarkSessionImpl implements BenchmarkSession {
    private final long warmupNanos;
    private final long durationNanos;
    private final FrameSamples samples = new FrameSamples();

    private long readyAtNanos;
    private long sampleStartedAtNanos;
    private long previousFrameEndNanos;
    private long lastObservedNanos;
    private boolean clockObserved;
    private boolean worldReadyObserved;
    private boolean screenshotRequested;
    private boolean screenshotCompleted;
    private boolean sampleStarted;
    private boolean sampleFinished;

    BenchmarkSessionImpl(int warmupSeconds, int durationSeconds) {
        if (warmupSeconds < 0 || durationSeconds <= 0) {
            throw new IllegalArgumentException("Benchmark requires non-negative warmup and positive duration");
        }
        warmupNanos = TimeUnit.SECONDS.toNanos(warmupSeconds);
        durationNanos = TimeUnit.SECONDS.toNanos(durationSeconds);
    }

    @Override
    public Step onRenderEnd(long nowNanos, boolean worldReady) {
        if (sampleFinished) {
            return Step.SAMPLE_FINISHED;
        }
        if (clockObserved && nowNanos - lastObservedNanos < 0L) {
            throw new IllegalArgumentException("Render tick clock moved backwards during benchmark");
        }
        clockObserved = true;
        lastObservedNanos = nowNanos;
        if (!worldReady) {
            if (sampleStarted) {
                throw new IllegalStateException("Benchmark world became unavailable during sampling");
            }
            return Step.WAITING_FOR_WORLD;
        }
        if (!worldReadyObserved) {
            worldReadyObserved = true;
            readyAtNanos = nowNanos;
        }
        if (sampleStarted) {
            samples.add(nowNanos - previousFrameEndNanos);
            previousFrameEndNanos = nowNanos;
            if (nowNanos - sampleStartedAtNanos >= durationNanos) {
                sampleFinished = true;
                return Step.SAMPLE_FINISHED;
            }
            return Step.SAMPLE_RUNNING;
        }
        if (!screenshotRequested) {
            if (nowNanos - readyAtNanos < warmupNanos) {
                return Step.WARMING_UP;
            }
            screenshotRequested = true;
            return Step.SAVE_SCREENSHOT;
        }
        if (!screenshotCompleted) {
            return Step.WAITING_FOR_SAMPLE_FRAME;
        }
        sampleStarted = true;
        sampleStartedAtNanos = nowNanos;
        previousFrameEndNanos = nowNanos;
        return Step.SAMPLE_STARTED;
    }

    @Override
    public void markScreenshotComplete() {
        if (!screenshotRequested || screenshotCompleted) {
            throw new IllegalStateException("Screenshot completion was reported outside the warmup transition");
        }
        screenshotCompleted = true;
    }

    @Override
    public long sampleCount() {
        return samples.size();
    }

    @Override
    public long frameTimeNanos(long index) {
        return samples.get(index);
    }

    @Override
    public double elapsedSeconds(long nowNanos) {
        if (!sampleStarted) {
            throw new IllegalStateException("Sample elapsed time is unavailable before sampling starts");
        }
        long endNanos = sampleFinished ? previousFrameEndNanos : nowNanos;
        if (endNanos - previousFrameEndNanos < 0L) {
            throw new IllegalArgumentException("Elapsed time precedes the last sample");
        }
        return (double) (endNanos - sampleStartedAtNanos) / TimeUnit.SECONDS.toNanos(1);
    }

    @Override
    public Path writeCsv(Path outputDirectory) throws IOException {
        if (!sampleFinished) {
            throw new IllegalStateException("Benchmark samples must be complete before export");
        }
        Files.createDirectories(outputDirectory);
        Path csvPath = Files.createTempFile(outputDirectory, "actinium-benchmark-", ".csv");
        try (BufferedWriter writer = Files.newBufferedWriter(csvPath, StandardCharsets.UTF_8,
                StandardOpenOption.WRITE)) {
            writer.write("frameIndex,frameTimeNanos");
            writer.newLine();
            for (long index = 0; index < samples.size(); index++) {
                writer.write(Long.toString(index + 1));
                writer.write(',');
                writer.write(Long.toString(samples.get(index)));
                writer.newLine();
            }
        }
        return csvPath.toAbsolutePath().normalize();
    }
}
