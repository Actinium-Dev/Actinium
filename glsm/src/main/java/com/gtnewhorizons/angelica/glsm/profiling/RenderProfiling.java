package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Supplies allocation-free disabled calls in ordinary artifacts. */
public final class RenderProfiling {
    private static volatile RenderProfiler profiler;
    private static final ProfileSnapshot EMPTY = new ProfileSnapshot(0, List.of(), Map.of(), Map.of(), 0);

    private RenderProfiling() {}

    /** Installs the lifetime-stable implementation during DEBUG initialization. */
    public static synchronized void install(RenderProfiler receiver) {
        if (profiler != null) throw new IllegalStateException("CPU profiler already installed");
        profiler = Objects.requireNonNull(receiver);
    }

    public static boolean isEnabled() { return profiler != null && profiler.isEnabled(); }
    public static long beginCpu(ProfilePoint point) { return profiler == null ? 0 : profiler.beginCpu(point); }
    public static long beginCpu(ProfilePoint point, long frameId) {
        return profiler == null ? 0 : profiler.beginCpu(point, frameId);
    }
    public static long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos) {
        return profiler == null ? 0 : profiler.beginCpu(point, frameId, queueWaitNanos);
    }
    public static void endCpu(long token) { if (token != 0) profiler.endCpu(token); }
    public static long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos, long taskId) {
        return profiler == null ? 0 : profiler.beginCpu(point, frameId, queueWaitNanos, taskId);
    }
    public static TaskTrace submitTask(ProfilePoint point, long frameId) {
        return profiler == null ? null : profiler.submitTask(point, frameId);
    }
    public static void taskEvent(TaskTrace task, TaskEvent.Stage stage, long cpuToken, long uploadBytes) {
        if (task != null) profiler.taskEvent(task, stage, cpuToken, uploadBytes);
    }
    public static void recordCpu(ProfilePoint point, long frameId, long startNanos, long endNanos, String detail) {
        if (profiler != null) profiler.recordCpu(point, frameId, startNanos, endNanos, detail);
    }
    public static void detail(long token, String detail) { if (token != 0) profiler.detail(token, detail); }
    public static void add(ProfileCounter counter, long amount) { if (profiler != null) profiler.add(counter, amount); }
    public static void set(ProfileGauge gauge, long value) { if (profiler != null) profiler.set(gauge, value); }
    public static void set(ProfileGauge gauge, Object owner, long value) {
        if (profiler != null) profiler.set(gauge, owner, value);
    }
    public static void removeGaugeOwner(Object owner) { if (profiler != null) profiler.removeGaugeOwner(owner); }
    public static ProfileSnapshot snapshot() { return profiler == null ? EMPTY : profiler.snapshot(); }
    public static void poll(boolean force) { if (profiler != null) profiler.poll(force); }
}
