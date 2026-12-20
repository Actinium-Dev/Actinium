package com.dhj.actinium.texture;

import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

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
                "test:blocks/leaves", 2, true, MipmapGeneration.CELERITAS);

        assertEquals(SpriteTransparencyLevel.TRANSLUCENT, preparation.transparency());
        assertEquals(MipmapStrategy.DEFAULT, preparation.strategy());
        assertEquals(0x00FF0000, binary[1]);
        assertEquals(0x000000FF, translucent[1]);
    }

    @Test
    void translucentBlockRetainsFaintEdgesAndAuthoredMips() {
        int[][] frame = {{0x01FF0000, 0, 0, 0x010000FF}};
        var prepared = SpriteMipPixels.prepare(List.<int[][]>of(frame),
                "test:blocks/pane", 2, true, MipmapGeneration.CELERITAS);
        int result = prepared.generate(frame, 2, 1)[1][0];
        assertEquals(1, result >>> 24);
        assertEquals(0, result & 0xFF00);
        assertEquals(188, result & 255, 1);
        assertEquals(result & 255, (result >>> 16) & 255);
        int[][] rotated = {{0, 0x01FF0000, 0x010000FF, 0}};
        assertEquals(result, prepared.generate(rotated, 2, 1)[1][0]);
        int[][] authored = {new int[16], {0x66112233, 0x9B112233, 0xA3112233, 0x66112233}};
        var chain = prepared.generate(authored, 4, 2);
        assertSame(authored[1], chain[1]);
        assertEquals(0x83112233, chain[2][0]);
        assertNull(prepared.generate(frame, 2, 2));
    }

    @Test
    void customAndItemSpritesStillDelegateCeleritasMipmaps() {
        for (String path : List.of("test:items/pane", "test:gui/pane")) {
            int[][] frame = {{0x80FF0000, 0, 0, 0}};
            var prepared = SpriteMipPixels.prepare(List.<int[][]>of(frame), path, 2, true, MipmapGeneration.CELERITAS);
            assertNull(prepared.generate(frame, 2, 1));
        }
    }

    @Test
    void binaryLeafFramesUseTheirOwnDarkestColor() {
        int[] first = {0xFF304080, 0, 0xFFFFFFFF, 0};
        int[] second = {0xFF804030, 0xFFFFFFFF, 0, 0};

        var preparation = SpriteMipPixels.prepare(List.of(new int[][]{first}, new int[][]{second}),
                "test:blocks/leaves", 2, true, MipmapGeneration.CELERITAS);

        assertEquals(MipmapStrategy.FOLIAGE, preparation.strategy());
        assertEquals(0x00243060, first[1]);
        assertEquals(0x00603024, second[3]);
        assertEquals(0xFF304080, first[0]);
    }

    @Test
    void disabledMipmapsStillClassifyTheSpriteWithoutChangingPixels() {
        int[] base = {0xFF304080, 0};

        var preparation = SpriteMipPixels.prepare(List.<int[][]>of(new int[][]{base}),
                "test:blocks/leaves", 2, false, MipmapGeneration.MODERN);

        assertEquals(SpriteTransparencyLevel.TRANSPARENT, preparation.transparency());
        assertEquals(MipmapStrategy.DEFAULT, preparation.strategy());
        assertNull(preparation.generate(new int[][]{base}, 2, 0));
        assertEquals(0, base[1]);
    }

    @Test
    void vanillaDelegatesLeafFramesWithoutFillingHoles() {
        int[][] frame = {{0xFFFF0000, 0, 0, 0}};
        var preparation = SpriteMipPixels.prepare(List.<int[][]>of(frame),
                "test:blocks/leaves", 2, true, MipmapGeneration.VANILLA);

        assertEquals(SpriteTransparencyLevel.TRANSPARENT, preparation.transparency());
        assertNull(preparation.generate(frame, 2, 1));
        assertEquals(0, frame[0][1]);
    }

    @Test
    void modernFillsCutoutBlocksButKeepsItemColors() {
        int[][] block = {{0xFFFF0000, 0, 0, 0xFF0000FF}};
        int[][] item = {block[0].clone()};
        var blocks = SpriteMipPixels.prepare(List.<int[][]>of(block),
                "test:blocks/grass", 2, true, MipmapGeneration.MODERN);
        var items = SpriteMipPixels.prepare(List.<int[][]>of(item),
                "test:items/grass", 2, true, MipmapGeneration.MODERN);

        assertEquals(0, block[0][1]);
        assertEquals(0x00FF0000, blocks.generate(block, 2, 1)[0][1]);
        assertEquals(0, items.generate(item, 2, 1)[0][1]);
    }
}
