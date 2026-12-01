package com.dhj.actinium.debug;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AutoEnterRecentWorldDebugTest {
    @Test
    void selectsTheLocalWorldWithTheLatestLastPlayedTime() {
        LocalWorld older = new LocalWorld("older", 100L);
        LocalWorld newest = new LocalWorld("newest", 300L);
        LocalWorld middle = new LocalWorld("middle", 200L);

        assertSame(newest, AutoEnterRecentWorldDebug.mostRecentlyPlayed(
            List.of(older, newest, middle), LocalWorld::lastPlayed));
    }

    @Test
    void returnsNoWorldForAnEmptySaveList() {
        assertNull(AutoEnterRecentWorldDebug.mostRecentlyPlayed(List.of(), LocalWorld::lastPlayed));
    }

    @Test
    void explicitlySelectedBenchmarkWorldTakesPrecedenceOverRecency() {
        LocalWorld target = new LocalWorld("benchmark-copy", 100L);
        LocalWorld recent = new LocalWorld("user-world", 300L);
        assertSame(target, AutoEnterRecentWorldDebug.namedWorld(
            List.of(recent, target), LocalWorld::name, "benchmark-copy"));
        assertThrows(IllegalArgumentException.class, () -> AutoEnterRecentWorldDebug.namedWorld(
            List.of(recent), LocalWorld::name, "benchmark-copy"));
    }

    @Test
    void waitsForTheWorldWarmupAndAFrameAfterTheScreenshotBeforeSampling() {
        AutoEnterWorldBenchmark.Timeline timeline = new AutoEnterWorldBenchmark.Timeline(2, 3);
        long second = TimeUnit.SECONDS.toNanos(1);
        long readyAt = 100L;

        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.WAITING_FOR_WORLD, timeline.onRenderEnd(readyAt, false));
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.WARMING_UP, timeline.onRenderEnd(readyAt, true));
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.WARMING_UP,
            timeline.onRenderEnd(readyAt + 2L * second - 1L, true));
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.SAVE_SCREENSHOT,
            timeline.onRenderEnd(readyAt + 2L * second, true));

        timeline.markScreenshotComplete();
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.SAMPLE_STARTED,
            timeline.onRenderEnd(readyAt + 2L * second + 20L, true));
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.SAMPLE_RUNNING,
            timeline.onRenderEnd(readyAt + 5L * second + 19L, true));
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.SAMPLE_FINISHED,
            timeline.onRenderEnd(readyAt + 5L * second + 20L, true));
        assertEquals(3.0, timeline.elapsedSeconds(readyAt + 5L * second + 20L));
        assertEquals(AutoEnterWorldBenchmark.Timeline.Step.SAMPLE_FINISHED,
            timeline.onRenderEnd(readyAt + 6L * second, true));
    }

    @Test
    void storesFrameIntervalsInOrderWhenPrimitiveStorageGrows() {
        FrameSamples samples = new FrameSamples();
        int sampleCount = 5000;

        for (int frameIndex = 0; frameIndex < sampleCount; frameIndex++) {
            samples.add(frameIndex * 1000L + 500L);
        }

        assertEquals(sampleCount, samples.size());
        for (int frameIndex = 0; frameIndex < sampleCount; frameIndex++) {
            assertEquals(frameIndex * 1000L + 500L, samples.get(frameIndex));
        }
    }

    @Test
    void abortsTheBenchmarkOnDisconnectAndOnTitleReturnBeforeWorldLoad() {
        assertTrue(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(false, true, false, true));
        assertTrue(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(false, false, true, false));
        assertFalse(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(false, false, true, true));
        assertFalse(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(true, true, false, false));
    }

    private record LocalWorld(String name, long lastPlayed) {
    }
}
