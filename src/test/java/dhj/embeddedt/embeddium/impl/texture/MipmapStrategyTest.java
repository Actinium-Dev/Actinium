package dhj.embeddedt.embeddium.impl.texture;

import dhj.embeddedt.embeddium.api.util.ColorARGB;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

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
