package com.dhj.actinium.mixinterface.features.iris;

/** Marks particles that open and draw their own tessellator buffer. */
public interface IndependentParticleDraw {
    /** Returns the GL attribute groups to restore after this particle draws. */
    default int actinium$independentDrawStateMask() {
        return 0;
    }
}
