package com.dhj.actinium.api.render.framegeneration;

/** Creates the render-thread session used to generate presentation frames. */
public interface FrameGenerationProvider {
    /** Opens a session after the render thread has validated the current display capabilities. */
    FrameGenerationSession open();
}