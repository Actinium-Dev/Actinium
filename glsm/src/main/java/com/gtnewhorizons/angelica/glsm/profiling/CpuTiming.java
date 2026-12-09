package com.gtnewhorizons.angelica.glsm.profiling;

/** One sampled CPU interval, retaining the frame and parent at its beginning. */
public record CpuTiming(long token, long parentToken, long frameId, long threadId, ProfilePoint point,
                        long startNanos, long endNanos, long queueWaitNanos, String detail, long taskId) {
    public long elapsedNanos() { return endNanos - startNanos; }
}
