package com.gtnewhorizons.angelica.glsm.debug;

import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.Source;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.Stage;

/** Accepts GL performance measurements without loading diagnostic implementations in ordinary builds. */
public interface GlPerfDiagnostics {
    /** Reports the effective GUI setting for this installed implementation. */
    boolean isEnabled();
    /** Starts a fresh collection session when the GUI setting changes. */
    boolean configure(boolean enabled);
    /** Returns a sampled interval token, or zero when collection skips the invocation. */
    long begin(Stage stage);
    /** Completes a sampled invocation on its originating thread, including after collection stops. */
    void end(Stage stage, long token);
    /** Records an explicitly timed operation using monotonic timestamps. */
    void record(Stage stage, long startNanos, long endNanos);
    /** Counts a draw source or a depth copy decision in the current diagnostics window. */
    void count(Source source);
    /** Counts a buffer-builder draw by its supplied source and mode, with sampled vertex sizes. */
    void countBufferBuilder(String source, int drawMode, int vertexCount);
    /** Samples upload sizes under an explicit source without inspecting the Java stack. */
    void countClientArrayUpload(String source, int totalBytes);
    /** Accounts for both the fence owner and total polling duration. */
    void recordFencePoll(FenceSource source, long startNanos, long endNanos);
    /** Accounts for storage released after a fence completes. */
    void recordFenceReclaim(int bytes);
    /** Observes the highest pending fence count in the report window. */
    void recordFenceQueueDepth(int depth);
    /** Emits due reports on the render thread, where registered supplemental providers run. */
    void pollCounters();
}
