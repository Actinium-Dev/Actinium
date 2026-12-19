package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;

import java.util.Objects;
import java.util.Set;

/** Immutable presentation inputs borrowed by a frame generation session. */
public record PresentationFrame(int hudlessTexture, int completeTexture, Integer transparentUiTexture,
                                FrameTiming timing, RenderSize size, Set<HistoryResetReason> historyResetReasons) {
    public PresentationFrame {
        if (hudlessTexture <= 0) throw new IllegalArgumentException("HUD-less texture id must be positive");
        if (completeTexture <= 0) throw new IllegalArgumentException("Complete frame texture id must be positive");
        if (transparentUiTexture != null && transparentUiTexture <= 0) {
            throw new IllegalArgumentException("Transparent UI texture id must be positive");
        }
        Objects.requireNonNull(timing, "timing");
        Objects.requireNonNull(size, "size");
        historyResetReasons = Set.copyOf(Objects.requireNonNull(historyResetReasons, "historyResetReasons"));
    }
}