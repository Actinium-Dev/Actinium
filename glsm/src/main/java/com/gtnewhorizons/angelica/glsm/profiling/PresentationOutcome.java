package com.gtnewhorizons.angelica.glsm.profiling;

/** Distinguishes completed native presentation from requests that never reached it. */
public enum PresentationOutcome {
    /** The native presentation call returned successfully. */
    COMPLETED,
    /** No slot was available for a nonblocking request. */
    SKIPPED,
    /** The executor or event pump rejected the request before presentation. */
    CANCELLED,
    /** The event pump or native presentation call failed during execution. */
    FAILED
}
