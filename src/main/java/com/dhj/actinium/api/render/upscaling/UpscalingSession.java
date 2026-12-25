package com.dhj.actinium.api.render.upscaling;

import com.dhj.actinium.api.render.world.WorldRenderContext;
import com.dhj.actinium.api.render.world.WorldRenderFrame;

/** Holds an algorithm's resources until the selection ends or the client leaves the world. Callbacks run on the render thread. */
public interface UpscalingSession {
    /** Chooses whether and at what resolution to process the upcoming world frame. */
    FramePlan plan(WorldRenderContext context);

    /**
     * Reads the source and writes the entire output color area. Use Actinium's GLSM-tracked calls for ordinary
     * GL state changes. Restore state changed outside GLSM and untracked state, such as image and shader storage
     * buffer bindings, on every exit. Issue all required memory barriers for output writes before returning.
     */
    void upscale(WorldRenderFrame frame);

    /** Releases addon-owned resources when Actinium ends the session. */
    void close(CloseReason reason);
}
