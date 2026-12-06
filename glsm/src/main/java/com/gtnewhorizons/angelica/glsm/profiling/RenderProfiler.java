package com.gtnewhorizons.angelica.glsm.profiling;

/** Collects CPU intervals and workload metrics without exposing implementation or native handles. */
public interface RenderProfiler {
    /** Reports whether new intervals are accepted; existing tokens retain their original lifetime. */
    boolean isEnabled();
    /** Inherits an active parent interval frame, or captures the current render frame for a root interval. */
    long beginCpu(ProfilePoint point);
    /** Returns a unique interval token, or zero when disabled or skipped by sampling. */
    default long beginCpu(ProfilePoint point, long frameId) { return beginCpu(point, frameId, -1); }
    /** Attaches measured task queue time, or -1 when no submission timestamp was captured. */
    long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos);
    /** Associates a task execution interval; zero explicitly marks an untracked submission. */
    long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos, long taskId);
    /** Captures a queued task, returning null when collection is disabled. */
    TaskTrace submitTask(ProfilePoint point, long frameId);
    /** Records retained task transitions even after collection is disabled; -1 denotes unknown upload bytes. */
    void taskEvent(TaskTrace task, TaskEvent.Stage stage, long cpuToken, long uploadBytes);
    /** Ends a token on its issuing thread in reverse nesting order, even after disabling collection. */
    void endCpu(long token);
    /** Imports measured timestamps without resampling; inherits the active parent frame or uses frameId. */
    void recordCpu(ProfilePoint point, long frameId, long startNanos, long endNanos, String detail);
    /** Attaches sampled interval context without registering dynamic profiling point names. */
    void detail(long token, String detail);
    /** Adds a nonnegative quantity to a cumulative counter. */
    void add(ProfileCounter counter, long amount);
    /** Publishes the current value of a workload gauge. */
    default void set(ProfileGauge gauge, long value) { set(gauge, gauge, value); }
    /** Publishes one owner contribution; snapshots sum all owners without one world overwriting another. */
    void set(ProfileGauge gauge, Object owner, long value);
    /** Releases all gauge contributions when their owner is destroyed, including while disabled. */
    void removeGaugeOwner(Object owner);
    /** Captures all thread statistics without resetting another consumer's baseline. */
    ProfileSnapshot snapshot();
    /** Publishes due diagnostics from the render thread; force emits a partial final window. */
    void poll(boolean force);
}
