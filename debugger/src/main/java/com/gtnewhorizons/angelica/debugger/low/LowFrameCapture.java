package com.gtnewhorizons.angelica.debugger.low;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Transfers a bounded immutable capture to background analysis and export. */
public record LowFrameCapture(long sessionId, long triggerNanos, long endNanos, Set<String> triggers,
                              long triggerCount, boolean interrupted, LowFrameStatistics baseline,
                              LowFrameStatistics recent, LowFrameSettings settings, Map<String, String> environment,
                              List<FrameEvidence> evidence, long evictedEvents, long oversizedEvents, long rejectedReports) {
    public LowFrameCapture {
        triggers = Set.copyOf(triggers);
        environment = Map.copyOf(environment);
        evidence = List.copyOf(evidence);
    }
}
