package com.gtnewhorizons.angelica.glsm.profiling;

/** Retains the diagnostic context of one presentation request until its terminal outcome. */
public interface PresentationTrace {
    /** Binds the captured context on the presentation thread immediately before native presentation. */
    void begin();

    /** Records the outcome, restores the previous thread context, and releases the retained recording. */
    void finish(PresentationOutcome outcome);
}
