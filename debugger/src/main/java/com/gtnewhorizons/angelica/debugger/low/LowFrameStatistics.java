package com.gtnewhorizons.angelica.debugger.low;

import java.util.Arrays;
import java.util.Collection;

/** Computes low FPS from the mean of the slowest ceil(fraction * sampleCount) frames. */
public record LowFrameStatistics(int samples, long firstNanos, long lastNanos, double averageFps,
                                 Double onePercentFps, Double pointOnePercentFps, long maximumNanos) {
    public static LowFrameStatistics of(Collection<FrameSample> frames) {
        long[] times = frames.stream().filter(frame -> frame.state() == FrameSample.State.GAMEPLAY)
            .mapToLong(FrameSample::durationNanos).filter(value -> value > 0).toArray();
        if (times.length == 0) return new LowFrameStatistics(0, 0, 0, 0, null, null, 0);
        Arrays.sort(times);
        double total = 0;
        for (long time : times) total += time;
        long first = frames.stream().filter(frame -> frame.state() == FrameSample.State.GAMEPLAY)
            .mapToLong(FrameSample::startNanos).min().orElseThrow();
        long last = frames.stream().filter(frame -> frame.state() == FrameSample.State.GAMEPLAY)
            .mapToLong(FrameSample::endNanos).max().orElseThrow();
        return new LowFrameStatistics(times.length, first, last, times.length * 1e9 / total,
            low(times, 100), low(times, 1000), times[times.length - 1]);
    }
    private static Double low(long[] times, int fraction) {
        if (times.length < fraction) return null;
        int count = (times.length + fraction - 1) / fraction;
        double sum = 0;
        for (int i = times.length - count; i < times.length; i++) sum += times[i];
        return count * 1e9 / sum;
    }
}
