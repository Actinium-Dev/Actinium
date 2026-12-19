package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.WorldRenderFrame;

import java.util.List;
import java.util.Set;

/** Owns frame generation resources for one render-thread activation. */
public interface FrameGenerationSession {
    /** Borrows the completed world frame and timing data until the next session callback. */
    void prepare(WorldRenderFrame frame, FrameTiming timing, Set<HistoryResetReason> reasons);

    /** Generates presentation frames in the order in which they should be displayed. */
    List<GeneratedFrame> generate(PresentationFrame frame);

    /** Releases resources owned by this session. */
    void close(CloseReason reason);
}