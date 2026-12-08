package com.gtnewhorizons.angelica.debugger.benchmark;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BenchmarkSessionTest {
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    @TempDir
    Path directory;

    @Test
    void waitsForWorldWarmupAndScreenshotAndExcludesTheirTimeFromSampling() {
        BenchmarkSession session = BenchmarkSession.create(2, 3);
        long readyAt = 100L;
        assertEquals(BenchmarkSession.Step.WAITING_FOR_WORLD, session.onRenderEnd(readyAt, false));
        assertEquals(BenchmarkSession.Step.WARMING_UP, session.onRenderEnd(readyAt, true));
        assertEquals(BenchmarkSession.Step.WARMING_UP, session.onRenderEnd(readyAt + 2 * SECOND - 1, true));
        assertEquals(BenchmarkSession.Step.SAVE_SCREENSHOT, session.onRenderEnd(readyAt + 2 * SECOND, true));
        assertEquals(BenchmarkSession.Step.WAITING_FOR_SAMPLE_FRAME, session.onRenderEnd(readyAt + 5 * SECOND, true));
        assertEquals(0, session.sampleCount());

        session.markScreenshotComplete();
        long start = readyAt + 6 * SECOND;
        assertEquals(BenchmarkSession.Step.SAMPLE_STARTED, session.onRenderEnd(start, true));
        assertEquals(BenchmarkSession.Step.SAMPLE_RUNNING, session.onRenderEnd(start + SECOND, true));
        assertEquals(BenchmarkSession.Step.SAMPLE_FINISHED, session.onRenderEnd(start + 3 * SECOND, true));
        assertEquals(2, session.sampleCount());
        assertEquals(SECOND, session.frameTimeNanos(0));
        assertEquals(2 * SECOND, session.frameTimeNanos(1));
        assertEquals(3.0, session.elapsedSeconds(start + 10 * SECOND));
        assertEquals(BenchmarkSession.Step.SAMPLE_FINISHED, session.onRenderEnd(start + 10 * SECOND, false));
        assertEquals(2, session.sampleCount());
    }

    @Test
    void storesAllIntervalsInOrderAcrossStorageGrowth() {
        BenchmarkSession session = start(100, 0);
        long now = 0;
        for (int index = 0; index < 5000; index++) {
            now += index * 1000L + 500L;
            assertEquals(BenchmarkSession.Step.SAMPLE_RUNNING, session.onRenderEnd(now, true));
        }
        assertEquals(5000, session.sampleCount());
        for (int index = 0; index < 5000; index++) {
            assertEquals(index * 1000L + 500L, session.frameTimeNanos(index));
        }
        assertThrows(IndexOutOfBoundsException.class, () -> session.frameTimeNanos(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> session.frameTimeNanos(5000));
    }

    @Test
    void exportsTheFinalOvershootingFrameAndPreservesEarlierExports() throws IOException {
        BenchmarkSession session = start(1, 0);
        session.onRenderEnd(100_000_000, true);
        session.onRenderEnd(1_100_000_000, true);
        Path first = session.writeCsv(directory.resolve("样本-замеры"));
        List<String> expected = List.of("frameIndex,frameTimeNanos", "1,100000000", "2,1000000000");
        assertEquals(expected, Files.readAllLines(first));
        assertEquals(1.1, session.elapsedSeconds(10 * SECOND));
        Path second = session.writeCsv(first.getParent());
        assertNotEquals(first, second);
        assertEquals(expected, Files.readAllLines(first));
        assertEquals(expected, Files.readAllLines(second));
    }

    @Test
    void rejectsExportBeforeCompletionAndReportsIoFailure() throws IOException {
        BenchmarkSession session = start(1, 0);
        assertThrows(IllegalStateException.class, () -> session.writeCsv(directory));
        session.onRenderEnd(SECOND, true);
        Path occupied = directory.resolve("occupied");
        Files.writeString(occupied, "existing data");
        assertThrows(IOException.class, () -> session.writeCsv(occupied));
        assertEquals("existing data", Files.readString(occupied));
    }

    @Test
    void rejectsInvalidTimingAndScreenshotTransitions() {
        assertThrows(IllegalArgumentException.class, () -> BenchmarkSession.create(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> BenchmarkSession.create(0, 0));
        BenchmarkSession session = BenchmarkSession.create(0, 1);
        assertThrows(IllegalStateException.class, session::markScreenshotComplete);
        assertThrows(IllegalStateException.class, () -> session.elapsedSeconds(0));
        session.onRenderEnd(0, true);
        session.markScreenshotComplete();
        assertThrows(IllegalStateException.class, session::markScreenshotComplete);
    }

    @Test
    void rejectsBackwardsTimeWithoutCollectingAnInvalidFrame() {
        BenchmarkSession session = start(1, -100);
        session.onRenderEnd(-50, true);
        assertThrows(IllegalArgumentException.class, () -> session.onRenderEnd(-51, true));
        assertThrows(IllegalArgumentException.class, () -> session.elapsedSeconds(-51));
        assertEquals(1, session.sampleCount());
        session.onRenderEnd(0, true);
        assertEquals(50, session.frameTimeNanos(1));
    }

    @Test
    void failsWhenTheWorldDisappearsDuringSampling() {
        BenchmarkSession session = start(1, 0);
        assertThrows(IllegalStateException.class, () -> session.onRenderEnd(SECOND, false));
        assertEquals(0, session.sampleCount());
    }

    @Test
    void handlesMonotonicClockWraparound() {
        long start = Long.MAX_VALUE - SECOND / 2;
        BenchmarkSession session = start(1, start);
        assertEquals(BenchmarkSession.Step.SAMPLE_FINISHED, session.onRenderEnd(start + SECOND, true));
        assertEquals(SECOND, session.frameTimeNanos(0));
        assertEquals(1.0, session.elapsedSeconds(start + 2 * SECOND));
    }

    private static BenchmarkSession start(int durationSeconds, long now) {
        BenchmarkSession session = BenchmarkSession.create(0, durationSeconds);
        session.onRenderEnd(now, true);
        session.markScreenshotComplete();
        assertEquals(BenchmarkSession.Step.SAMPLE_STARTED, session.onRenderEnd(now, true));
        return session;
    }
}
