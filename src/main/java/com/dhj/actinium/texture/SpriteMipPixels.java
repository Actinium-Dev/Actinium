package com.dhj.actinium.texture;

import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;

import java.util.List;
import java.util.function.BiFunction;

/** Access to sprite pixels during mipmap generation. */
public final class SpriteMipPixels {
    private SpriteMipPixels() { }

    /** Describes the shared render pass classification and mipmap strategy for a sprite's frames. */
    public record Preparation(SpriteTransparencyLevel transparency, MipmapStrategy strategy) {}

    /** Classifies all frames before rewriting holes, since a translucent frame changes the strategy for every frame. */
    public static Preparation prepare(List<int[][]> frames, String iconName, int width, boolean fillHoles) {
        var transparency = editBaseLevels(frames, SpriteTransparencyLevel.OPAQUE,
                (level, pixels) -> level.chooseNextLevel(SpriteTransparencyLevel.of(pixels)));
        if (!fillHoles || iconName == null || !iconName.startsWith("block", iconName.indexOf(':') + 1)) {
            return new Preparation(transparency, MipmapStrategy.DEFAULT);
        }
        var strategy = MipmapStrategy.choose(iconName, transparency);
        editBaseLevels(frames, strategy, (selected, pixels) -> {
            selected.fillHoles(pixels, width);
            return selected;
        });
        return new Preparation(transparency, strategy);
    }

    /**
     * Visits each non-null base mip in list order and passes the returned state to the next visit.
     * The editor may change pixel values in place. Its array is valid for the duration of the
     * call, including nested reads, and must not be retained. Edits are visible to mipmap
     * generation and to other frames that share that level. The list must not be restructured
     * during traversal. Frame-storage integrations can specialize this entry point.
     */
    public static <S> S editBaseLevels(List<int[][]> frames, S state, BiFunction<S, int[], S> editor) {
        for (int[][] frame : frames) {
            if (frame != null && frame.length != 0 && frame[0] != null) {
                state = editor.apply(state, frame[0]);
            }
        }
        return state;
    }
}
