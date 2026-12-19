package com.dhj.actinium.resourcepack.hd;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.image.BufferedImage;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class HdMipmapTilesTest {
    @ParameterizedTest
    @ValueSource(ints = {
        BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_4BYTE_ABGR,
        BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_INT_ARGB_PRE
    })
    void matchesFullChainAcrossTileBoundariesAndPartialTiles(int imageType) {
        var image = new BufferedImage(1047, 533, imageType).getSubimage(3, 5, 1040, 528);
        var random = new Random(1234);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int alpha = switch ((x & 1) | ((y & 1) << 1)) {
                    case 0 -> 255;
                    case 1 -> (y & 2) == 0 ? 0 : 137;
                    default -> 0;
                };
                image.setRGB(x, y, alpha << 24 | (random.nextInt() & 0x00ffffff));
            }
        }

        assertMatchesFullChain(image, 4);
    }

    @Test
    void combinesPixelsFromNeighboringTilesAtCoarseLevels() {
        var image = new BufferedImage(1024, 1024, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int red = x >> 2 & 255;
                int blue = y >> 2 & 255;
                image.setRGB(x, y, 0xff000000 | red << 16 | blue);
            }
        }

        assertMatchesFullChain(image, 10);
    }

    private static void assertMatchesFullChain(BufferedImage image, int levels) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[][] expected = HdMipmapTextures.generateMipmaps(image.getRGB(0, 0, width, height, null, 0, width), width, levels);
        int[][] actual = new int[levels + 1][];
        for (int level = 0; level <= levels; level++) {
            actual[level] = new int[expected[level].length];
        }

        HdMipmapTextures.forEachMipTile(image, levels, (level, x, y, tileWidth, tileHeight, pixels) -> {
            for (int row = 0; row < tileHeight; row++) {
                System.arraycopy(pixels, row * tileWidth, actual[level], (y + row) * (width >> level) + x, tileWidth);
            }
        });

        for (int level = 0; level <= levels; level++) {
            assertArrayEquals(expected[level], actual[level], "Mip level " + level);
        }
    }
}
