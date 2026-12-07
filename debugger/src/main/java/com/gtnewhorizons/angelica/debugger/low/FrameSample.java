package com.gtnewhorizons.angelica.debugger.low;

/** Separates gameplay statistics from intentional pauses, loading and warmup. */
public record FrameSample(long frameId, long startNanos, long endNanos, State state, long environmentId) {
    public enum State { GAMEPLAY, LOADING, PAUSED, BACKGROUND, GUI, WARMUP, FAILED }
    public long durationNanos() { return endNanos - startNanos; }
}
