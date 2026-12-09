package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.Objects;

/** Routes GPU instrumentation to the DEBUG implementation with an allocation-free disabled path. */
public final class GpuTimings {
    private static volatile GpuProfiler profiler;

    private GpuTimings() {}

    /** Installs the stable receiver before rendering starts. */
    public static synchronized void install(GpuProfiler receiver) {
        if (profiler != null) throw new IllegalStateException("GPU profiler already installed");
        profiler = Objects.requireNonNull(receiver);
    }

    public static long begin(GpuStage stage) {
        return profiler == null ? 0 : profiler.begin(RenderFrames.current(), stage);
    }

    public static long begin(GpuStage stage, String detail) {
        return profiler == null ? 0 : profiler.begin(RenderFrames.current(), stage, detail);
    }

    public static void end(long token) {
        if (token != 0) profiler.end(token);
    }

    public static void poll() {
        if (profiler != null) profiler.poll();
    }

    public static void closeCurrentContext() {
        if (profiler != null) profiler.closeCurrentContext();
    }

    public static void retireContext(Object context) {
        if (profiler != null) profiler.retireContext(context);
    }

    public static long beginView(RenderViewKind kind) {
        return profiler == null ? 0 : profiler.beginView(kind);
    }

    public static void endView(long token) {
        if (token != 0) profiler.endView(token);
    }

    public static GpuTiming latest(GpuStage stage) {
        return profiler == null ? null : profiler.latest(stage);
    }

    public static GpuTiming latest(GpuStage stage, String detail) {
        return profiler == null ? null : profiler.latest(stage, detail);
    }

    public static GpuProfiler.Status status() {
        return profiler == null ? new GpuProfiler.Status(GpuProfiler.Capability.DISABLED, 0, 0, 0, 0, 0, 0)
            : profiler.status();
    }
}
