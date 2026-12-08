package com.gtnewhorizons.angelica.glsm.profiling;

/** Immutable task evidence; upload tokens identify a shared CPU batch, not GPU completion. */
public record TaskEvent(TaskTrace task, Stage stage, long frameId, long threadId, long timestampNanos,
                        long cpuToken, long uploadBytes) {
    /** Distinguishes completed work, cancellation, rejected results and upload submission failures. */
    public enum Stage {
        QUEUED, EXECUTION_STARTED, EXECUTED, CANCELLED, FAILED,
        UPLOAD_STARTED, UPLOAD_SUBMITTED, UPLOAD_BATCH_FAILED,
        DISCARDED_STALE, DISCARDED_SUPERSEDED, DISCARDED_DISPOSED, DISCARDED_SHUTDOWN, DISCARDED_ABORTED
    }
}
