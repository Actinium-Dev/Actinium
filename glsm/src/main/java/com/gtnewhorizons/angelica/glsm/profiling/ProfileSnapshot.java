package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.Map;

/** Captures game workload metrics for independent diagnostic consumers. */
public record ProfileSnapshot(long timestampNanos, Map<ProfileCounter, Long> counters,
                              Map<ProfileGauge, Long> gauges) {
    public ProfileSnapshot {
        counters = Map.copyOf(counters);
        gauges = Map.copyOf(gauges);
    }

}
