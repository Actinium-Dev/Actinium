package com.gtnewhorizons.angelica.debugger.low;

/** Defines detection windows and separate history and report-storage budgets. */
public record LowFrameSettings(int spikeMillis, int lowMillis, int relativePercent, int windowSeconds,
                               int sustainedSeconds, int beforeSeconds, int afterSeconds, int cooldownSeconds,
                               int warmupSeconds, int historyMiB, int diskMiB, int gpuWaitMillis) {
    public LowFrameSettings {
        if (spikeMillis < 1 || lowMillis < 1 || relativePercent < 101 || windowSeconds < 1
            || sustainedSeconds < 1 || beforeSeconds < 0 || afterSeconds < 1 || cooldownSeconds < 0
            || warmupSeconds < 0 || historyMiB < 1 || diskMiB < 1 || gpuWaitMillis < 0) {
            throw new IllegalArgumentException("Invalid low-frame monitoring settings");
        }
    }
    public long historyBytes() { return historyMiB * 1024L * 1024; }
    public long diskBytes() { return diskMiB * 1024L * 1024; }
    public long historyNanos() { return Math.max(beforeSeconds, windowSeconds * 2L) * 1_000_000_000L; }
}
