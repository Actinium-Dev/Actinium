package com.dhj.actinium.api.render.upscaling;

import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;

import java.util.Set;

/** Extends an upscaling session with temporal inputs and projection control. */
public interface TemporalSession extends UpscalingSession {
    /** Chooses the offset for the candidate frame after any pending history invalidation. */
    ProjectionJitter jitter(FrameTiming timing, RenderSize input);

    /** Discards temporal history before the next jitter callback. */
    void invalidateHistory(Set<HistoryResetReason> reasons);
}
