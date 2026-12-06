package com.gtnewhorizons.angelica.glsm.profiling;

/** Captures request identity independently of the presentation thread and its execution time. */
@FunctionalInterface
public interface PresentationDiagnostics {
    /** Retains an active recording, or returns null while all presentation diagnostics are disabled. */
    PresentationTrace capture(long frameId, long submissionId, long requestedNanos, boolean loading);
}
