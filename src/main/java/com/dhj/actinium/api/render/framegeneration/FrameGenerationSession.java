package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.WorldRenderFrame;

import java.util.List;
import java.util.Set;

/** Owns frame generation resources for one render-thread activation. */
public interface FrameGenerationSession {
    /**
     * Borrows read-only world textures before upscaling. Copy inputs needed by generate() before returning.
     * Nonempty reset reasons invalidate the previous real frame.
     */
    void prepare(WorldRenderFrame frame, FrameTiming timing, Set<HistoryResetReason> reasons);

    /**
     * Returns native-sized images with UI composited, in chronological order before the real frame.
     * Keep the whole batch intact until displayed(), the next prepare() or close(), including across
     * Vulkan acquireImage() calls. Reset frames seed history without interpolation.
     */
    List<GeneratedFrame> generate(PresentationFrame frame);

    /**
     * Commits provider history after the real display swap. A skipped swap triggers history invalidation
     * at the next prepare callback. Sessions that keep no display-dependent state can ignore this event.
     */
    default void displayed(FrameTiming timing) {
    }

    /** Releases session resources. On DEVICE_LOST the original GL names are no longer valid. */
    void close(CloseReason reason);
}
