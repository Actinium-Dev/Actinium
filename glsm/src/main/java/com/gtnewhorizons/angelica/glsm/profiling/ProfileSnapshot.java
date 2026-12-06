package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.List;
import java.util.HashMap;
import java.util.Map;

/** Immutable cumulative statistics that can be consumed independently by logs, HUDs and reports. */
public record ProfileSnapshot(long timestampNanos, List<ThreadStats> threads,
                              Map<ProfileCounter, Long> counters, Map<ProfileGauge, Long> gauges,
                              long overflow) {
    public ProfileSnapshot {
        threads = List.copyOf(threads);
        counters = Map.copyOf(counters);
        gauges = Map.copyOf(gauges);
    }

    /** Provides stable cumulative totals even when completed threads are merged into the retired group. */
    public Map<ProfilePoint, PointStats> totals() {
        Map<ProfilePoint, PointStats> totals = new HashMap<>();
        for (ThreadStats thread : threads) {
            thread.points().forEach((point, stats) -> totals.merge(point, stats, (left, right) ->
                new PointStats(left.observed() + right.observed(), left.sampled() + right.sampled(),
                    left.totalNanos() + right.totalNanos(), Math.max(left.maximumNanos(), right.maximumNanos()))));
        }
        return Map.copyOf(totals);
    }

    /** Counts invocations separately from sampled time; sampled totals are never extrapolated. */
    public record PointStats(long observed, long sampled, long totalNanos, long maximumNanos) {}

    /** Identifies the thread that executed the intervals and its open sampled depth. */
    public record ThreadStats(long threadId, String threadName, Map<ProfilePoint, PointStats> points, int depth) {
        public ThreadStats { points = Map.copyOf(points); }
    }
}
