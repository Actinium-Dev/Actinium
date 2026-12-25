package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Set;

/**
 * Native-sized GL_TEXTURE_2D images borrowed during generate(). The HUD-free scene includes world
 * post-processing. The complete image includes the GUI and toasts. UI RGB is premultiplied by alpha.
 * Native hand inputs are present only when the hand pass runs after world reconstruction.
 */
public record PresentationFrame(int hudlessTexture, int completeTexture, @Nullable Integer transparentUiTexture,
                                FrameTiming timing, RenderSize size, Set<HistoryResetReason> historyResetReasons,
                                @Nullable NativeHandFrame nativeHand) {
    /** Describes a frame without a separate native-resolution hand pass. */
    public PresentationFrame(int hudlessTexture, int completeTexture, @Nullable Integer transparentUiTexture,
                             FrameTiming timing, RenderSize size, Set<HistoryResetReason> historyResetReasons) {
        this(hudlessTexture, completeTexture, transparentUiTexture, timing, size, historyResetReasons, null);
    }

    public PresentationFrame {
        if (hudlessTexture <= 0) throw new IllegalArgumentException("HUD-less texture id must be positive");
        if (completeTexture <= 0) throw new IllegalArgumentException("Complete frame texture id must be positive");
        if (transparentUiTexture != null && transparentUiTexture <= 0) {
            throw new IllegalArgumentException("Transparent UI texture id must be positive");
        }
        Objects.requireNonNull(timing, "timing");
        Objects.requireNonNull(size, "size");
        if (nativeHand != null && !nativeHand.motionVectors().size().equals(size)) {
            throw new IllegalArgumentException("Hand motion must match the presentation size");
        }
        historyResetReasons = Set.copyOf(Objects.requireNonNull(historyResetReasons, "historyResetReasons"));
    }
}
