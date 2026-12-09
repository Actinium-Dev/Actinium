package com.gtnewhorizons.angelica.glsm.profiling;

/** Carries query ownership and original CPU boundaries when a delayed GPU result arrives. */
public record GpuTiming(long frameId, long viewId, RenderViewKind viewKind, GpuStage stage, String detail,
                        long contextGeneration, long threadId, long cpuStartNanos, long cpuEndNanos,
                        long gpuStartNanos, long gpuEndNanos, long gpuNanos, Outcome outcome) {
    /** Explains missing measurements without presenting them as zero GPU time. */
    public enum Outcome { COMPLETED, CANCELLED, OVERFLOW, INVALID }
}
