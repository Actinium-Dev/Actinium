package com.gtnewhorizons.angelica.glsm.profiling;

/** Owns timestamp queries; every operation runs on the issuing thread and current context. */
public interface GpuProfiler {
    /** Starts an interval or returns zero when disabled or unable to reserve a query pair. */
    default long begin(long frameId, GpuStage stage) { return begin(frameId, stage, ""); }
    /** Adds a stable pass label when multiple passes have the same stage semantic. */
    long begin(long frameId, GpuStage stage, String detail);
    /** Ends the original interval even if collection was disabled after begin. */
    void end(long token);
    /** Reads only available results in the current context. */
    void poll();
    /** Cancels outstanding work and deletes queries before the current context is destroyed. */
    void closeCurrentContext();
    /** Cancels bookkeeping after native destruction has released a context's query objects. */
    void retireContext(Object context);
    /** Opens a nested view without assigning another display-frame number. */
    long beginView(RenderViewKind kind);
    /** Restores the parent view in reverse order on the opening thread. */
    void endView(long token);
    /** Returns the latest completed result for a HUD consumer without clearing statistics. */
    default GpuTiming latest(GpuStage stage) { return latest(stage, ""); }
    /** Selects one pass label without mixing shadow or nested-world results into the main-view HUD. */
    GpuTiming latest(GpuStage stage, String detail);
    /** Returns capability and loss counters without calling the graphics driver. */
    Status status();

    /** Capability is learned on the render thread; unavailable hardware never reports zero time. */
    enum Capability { DISABLED, UNCHECKED, AVAILABLE, UNSUPPORTED }

    /** Counts interval outcomes across all contexts for report completeness. */
    record Status(Capability capability, long submitted, long completed, long cancelled,
                  long overflow, long invalid, long pending) {}
}
