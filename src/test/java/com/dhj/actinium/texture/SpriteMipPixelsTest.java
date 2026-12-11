package com.dhj.actinium.texture;

import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpriteMipPixelsTest {
    @Test
    void editsOnlyPresentBaseLevelsInFrameOrderAndPreservesAliases() {
        int[] shared = {10};
        int[] higher = {100};
        List<int[][]> frames = Arrays.asList(null, new int[0][], new int[][]{null, higher},
                new int[][]{shared, higher}, new int[][]{shared});

        int result = SpriteMipPixels.editBaseLevels(frames, 1, (state, pixels) -> pixels[0] += state);

        assertEquals(22, result);
        assertEquals(22, shared[0]);
        assertEquals(100, higher[0]);
    }

    @Test
    void translucentFrameKeepsAllLeafFramesOnTheDefaultStrategy() {
        int[] binary = {0xFFFF0000, 0};
        int[] translucent = {0x800000FF, 0};

        var preparation = SpriteMipPixels.prepare(
                Arrays.asList(new int[][]{binary}, null, new int[][]{translucent}),
                "test:blocks/leaves", 2, true);

        assertEquals(SpriteTransparencyLevel.TRANSLUCENT, preparation.transparency());
        assertEquals(MipmapStrategy.DEFAULT, preparation.strategy());
        assertEquals(0x00FF0000, binary[1]);
        assertEquals(0x000000FF, translucent[1]);
    }

    @Test
    void binaryLeafFramesUseTheirOwnDarkestColor() {
        int[] first = {0xFF304080, 0, 0xFFFFFFFF, 0};
        int[] second = {0xFF804030, 0xFFFFFFFF, 0, 0};

        var preparation = SpriteMipPixels.prepare(List.of(new int[][]{first}, new int[][]{second}),
                "test:blocks/leaves", 2, true);

        assertEquals(MipmapStrategy.FOLIAGE, preparation.strategy());
        assertEquals(0x00243060, first[1]);
        assertEquals(0x00603024, second[3]);
        assertEquals(0xFF304080, first[0]);
    }

    @Test
    void disabledMipmapsStillClassifyTheSpriteWithoutChangingPixels() {
        int[] base = {0xFF304080, 0};

        var preparation = SpriteMipPixels.prepare(List.<int[][]>of(new int[][]{base}),
                "test:blocks/leaves", 2, false);

        assertEquals(SpriteTransparencyLevel.TRANSPARENT, preparation.transparency());
        assertEquals(MipmapStrategy.DEFAULT, preparation.strategy());
        assertEquals(0, base[1]);
    }
}
