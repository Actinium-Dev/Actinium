package com.gtnewhorizons.angelica.debugger.low;

/** Retains typed immutable evidence with its arrival time and conservative history accounting. */
public record FrameEvidence(long arrivedNanos, long frameId, Object value, long estimatedBytes) {}
