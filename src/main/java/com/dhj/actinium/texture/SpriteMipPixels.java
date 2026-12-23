package com.dhj.actinium.texture;

import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BiFunction;

/** Access to sprite pixels during mipmap generation. */
public final class SpriteMipPixels {
    private SpriteMipPixels() { }

    /** Describes the shared render pass classification and mipmap strategy for a sprite's frames. */
    public record Preparation(SpriteTransparencyLevel transparency, MipmapStrategy strategy,
                              MipmapGeneration generation, boolean item, boolean translucentBlock) {
        public Preparation(SpriteTransparencyLevel transparency, MipmapStrategy strategy,
                           MipmapGeneration generation, boolean item) {
            this(transparency, strategy, generation, item, false);
        }

        /** A null result delegates this frame to the loader's mipmap generator. */
        public int @Nullable [][] generate(int[][] frame, int width, int levels) {
            return switch (generation) {
                case VANILLA -> null;
                case CELERITAS -> strategy.generate(frame, width, levels, translucentBlock);
                case MODERN -> strategy.generateModern(frame, width, levels,
                        transparency == SpriteTransparencyLevel.TRANSPARENT, item);
            };
        }
    }

    /** Classifies all frames before rewriting holes, since a translucent frame changes the strategy for every frame. */
    public static Preparation prepare(List<int[][]> frames, String iconName, int width, boolean enabled,
                                      MipmapGeneration generation) {
        var transparency = editBaseLevels(frames, SpriteTransparencyLevel.OPAQUE,
                (level, pixels) -> level.chooseNextLevel(SpriteTransparencyLevel.of(pixels)));
        if (!enabled || generation == MipmapGeneration.VANILLA) {
            return new Preparation(transparency, MipmapStrategy.DEFAULT, MipmapGeneration.VANILLA, false);
        }
        int start = iconName == null ? 0 : iconName.indexOf(':') + 1;
        boolean block = iconName != null && iconName.startsWith("block", start);
        boolean item = iconName != null && (iconName.startsWith("items/", start) || iconName.startsWith("item/", start));
        var strategy = block ? MipmapStrategy.choose(iconName, transparency) : MipmapStrategy.DEFAULT;
        if (block && generation == MipmapGeneration.CELERITAS) {
            editBaseLevels(frames, strategy, (selected, pixels) -> {
                selected.fillHoles(pixels, width);
                return selected;
            });
        }
        // Keep the broad legacy prefix for hole filling, but restrict four-texel blending to block directories.
        boolean translucentBlock = block && transparency == SpriteTransparencyLevel.TRANSLUCENT
                && (iconName.startsWith("block/", start) || iconName.startsWith("blocks/", start))
                && !MipmapStrategy.isLeafSprite(iconName);
        return new Preparation(transparency, strategy, generation, item, translucentBlock);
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
