package com.gtnewhorizons.angelica.debugger.low;

import com.gtnewhorizons.angelica.glsm.profiling.PresentationOutcome;

/** Links asynchronous native presentation to the submitting frame, including requests skipped before execution. */
public record PresentationSample(long frameId, long submissionId, long requestedNanos, Long startedNanos,
                                 long finishedNanos, boolean loading, PresentationOutcome outcome) {}
