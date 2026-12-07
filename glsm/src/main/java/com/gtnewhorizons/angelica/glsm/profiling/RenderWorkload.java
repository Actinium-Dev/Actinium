package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.Map;

/** Preserves sampled work totals and maxima with their original thread, pass and frame range. */
public record RenderWorkload(long threadId, String category, String stage, String pass,
                             long firstFrame, long lastFrame, long samples,
                             Map<String, Long> totals, Map<String, Long> maxima) {
    public RenderWorkload {
        totals = Map.copyOf(totals);
        maxima = Map.copyOf(maxima);
    }
}
