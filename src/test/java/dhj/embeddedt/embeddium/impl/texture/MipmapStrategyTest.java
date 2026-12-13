package dhj.embeddedt.embeddium.impl.texture;

import dhj.embeddedt.embeddium.api.util.ColorARGB;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MipmapStrategyTest {
    @Test
    void defaultBlendPreservesVisibleColorAndAveragesOpacityAcrossFourTexels() {
        int visible = 0xFC125698;
        int hole = 0x00AABBCC;
        int result = MipmapStrategy.blend(hole, hole, hole, visible);

        assertEquals(ColorARGB.withAlpha(visible, ColorARGB.unpackAlpha(visible) / 4), result);
    }

    @Test
    void foliageLevelKeepsThinStripesCloseToTheBaseCoverage() {
        int width = 32;
        int height = 16;
        int[] base = new int[width * height];
        int[] ordinary = new int[width / 2];
        for (int i = 0; i < base.length; i++) {
            base[i] = i % width % 4 == 1 ? 0xFF60A040 : 0;
        }
        var foliage = MipmapStrategy.FOLIAGE.generate(new int[][]{base}, width, 1);
        for (int x = 0; x < ordinary.length; x++) {
            int i = 2 * x;
            ordinary[x] = MipmapStrategy.blend(base[i], base[i + 1], base[i + width], base[i + width + 1]);
        }

        double target = stripeCoverage(base, width);
        double foliageError = Math.abs(stripeCoverage(foliage[1], width / 2) - target);
        double ordinaryError = Math.abs(stripeCoverage(ordinary, width / 2) - target);
        assertTrue(foliageError < ordinaryError / 2, "expected the foliage mip to retain most of the stripe coverage");
        assertTrue(ColorARGB.unpackGreen(foliage[1][0]) < ColorARGB.unpackGreen(base[1]));
    }

    @Test
    void suppliedLevelSurvivesAndFeedsTheNextMissingLevel() {
        int[] base = new int[64];
        int[] supplied = new int[4];
        Arrays.fill(supplied, 0xFFFF0000);
        var chain = MipmapStrategy.FOLIAGE.generate(new int[][]{base, null, supplied}, 8, 3);

        assertSame(base, chain[0]);
        assertEquals(16, chain[1].length);
        assertSame(supplied, chain[2]);
        assertEquals(0xFFFF0000, chain[2][0]);
        assertEquals(1, chain[3].length);
        assertEquals(255, ColorARGB.unpackRed(chain[3][0]));
    }

    @Test
    void modernCutoutUsesNearestVisibleRgbWithoutWrappingRowsOrChangingAlpha() {
        int red = 0x80FF0000;
        int blue = 0xFF0000FF;
        int[] base = {
                0, 0, 0, 0, blue,
                0, 0, red, 0, 0
        };
        var chain = MipmapStrategy.DEFAULT.generateModern(new int[][]{base, null}, 5, 2, true, false);

        assertArrayEquals(new int[]{
                0xFF0000, 0xFF0000, 0xFF0000, 0x0000FF, blue,
                0xFF0000, 0xFF0000, red, 0xFF0000, 0x0000FF
        }, chain[0]);
        assertEquals(2, chain[1].length);
        assertEquals(0, chain[2].length);
    }

    @Test
    void modernTransparentColumnClearsHiddenRgbAndStopsDownsampling() {
        int[] base = {0x00FF0000, 0x0000FF00, 0x000000FF};
        var chain = MipmapStrategy.DEFAULT.generateModern(new int[][]{base}, 1, 2, true, false);

        assertArrayEquals(new int[3], chain[0]);
        assertEquals(0, chain[1].length);
        assertEquals(0, chain[2].length);
    }

    @Test
    void modernMeanAndItemsRetainHiddenRgbWhileBlocksFillItBeforeFiltering() {
        int[] base = {0xFFFF0000, 0x000000FF, 0x000000FF, 0x000000FF};
        var mean = MipmapStrategy.DEFAULT.generateModern(new int[][]{base.clone()}, 2, 1, false, false);
        var item = MipmapStrategy.DEFAULT.generateModern(new int[][]{base.clone()}, 2, 1, true, true);
        var block = MipmapStrategy.DEFAULT.generateModern(new int[][]{base.clone()}, 2, 1, true, false);
        var leaves = MipmapStrategy.FOLIAGE.generateModern(new int[][]{base.clone()}, 2, 1, false, false);

        assertArrayEquals(base, mean[0]);
        assertArrayEquals(base, item[0]);
        assertEquals(0x3F8900E1, mean[1][0]);
        assertEquals(0x458900E1, item[1][0]);
        assertEquals(0x45FF0000, block[1][0]);
        assertEquals(0x00BF0000, leaves[0][1]);
        assertEquals(0x8F890000, leaves[1][0]);
    }

    @Test
    void modernCutoutAndFoliageRetainThinStripes() {
        int width = 32;
        int[] base = new int[width * 8];
        Arrays.setAll(base, i -> i % 4 == 1 ? 0xFF60A040 : 0);
        var mean = MipmapStrategy.DEFAULT.generateModern(new int[][]{base}, width, 1, false, false);
        double target = stripeCoverage(base, width);
        double meanError = Math.abs(stripeCoverage(mean[1], width / 2) - target);
        for (var strategy : MipmapStrategy.values()) {
            var chain = strategy.generateModern(new int[][]{base.clone()}, width, 1, strategy == MipmapStrategy.DEFAULT, false);
            double error = Math.abs(stripeCoverage(chain[1], width / 2) - target);
            assertTrue(error < meanError / 2, strategy.name());
        }
    }

    @Test
    void modernSparseChainPreservesAuthoredPixelsAndUsesThemForMissingLevels() {
        int[] base = new int[16 * 16];
        base[0] = 0xFF00FF00;
        int[] supplied = new int[4 * 4];
        Arrays.fill(supplied, 0x40FF0000);
        int[] extra = {0x400000FF};
        int[][] frame = {base, null, supplied, null, extra};
        var chain = MipmapStrategy.DEFAULT.generateModern(frame, 16, 3, true, false);

        assertEquals(4, chain.length);
        assertSame(base, chain[0]);
        assertEquals(0, base[1]);
        assertEquals(8 * 8, chain[1].length);
        assertSame(supplied, chain[2]);
        assertEquals(0x40FF0000, supplied[0]);
        assertArrayEquals(new int[]{0x46FF0000, 0x46FF0000, 0x46FF0000, 0x46FF0000}, chain[3]);
        assertSame(extra, frame[4]);
        assertEquals(0x400000FF, extra[0]);
    }

    @Test
    void modernCompleteChainReturnsOnlyRequestedLevelsWithoutTruncatingInput() {
        int[] base = new int[16];
        int[] supplied = {0x80FF0000, 0, 0, 0};
        int[] extra = {0x400000FF};
        int[][] frame = {base, supplied, extra};
        var chain = MipmapStrategy.FOLIAGE.generateModern(frame, 4, 1, false, false);

        assertEquals(2, chain.length);
        assertSame(base, chain[0]);
        assertSame(supplied, chain[1]);
        assertEquals(0x80FF0000, supplied[0]);
        assertSame(extra, frame[2]);
        assertEquals(0x400000FF, extra[0]);
    }

    /** All rows are identical, so integrate the horizontal linear alpha ramps. */
    private static double stripeCoverage(int[] pixels, int width) {
        double threshold = AlphaCutoffParameter.HALF.cutoff() * 255;
        double passing = 0.0;
        for (int i = 1; i < width; i++) {
            int a = ColorARGB.unpackAlpha(pixels[i - 1]);
            int b = ColorARGB.unpackAlpha(pixels[i]);
            int low = Math.min(a, b);
            int high = Math.max(a, b);
            if (low > threshold) {
                passing++;
            } else if (high > threshold) {
                passing += (high - threshold) / (high - low);
            }
        }
        return passing / (width - 1);
    }
}
