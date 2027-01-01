package com.dhj.actinium.texture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.image.BufferedImage;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImagePixelsTest {
    private static BufferedImage picture(int type) {
        BufferedImage image = new BufferedImage(37, 21, type);
        Random random = new Random(1);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) image.setRGB(x, y, random.nextInt());
        }
        return image;
    }

    @ParameterizedTest
    @ValueSource(ints = {BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_4BYTE_ABGR})
    void subimageRowsMatchGetRgbWithPadding(int type) {
        BufferedImage image = picture(type).getSubimage(9, 5, 20, 13);
        int[] actual = new int[3 + 13 * 7];
        assertTrue(ImagePixels.read(image, 2, 3, 11, 7, actual, 3, 13));
        assertArrayEquals(image.getRGB(2, 3, 11, 7, new int[actual.length], 3, 13), actual);
    }

    @ParameterizedTest
    @ValueSource(ints = {BufferedImage.TYPE_4BYTE_ABGR_PRE, BufferedImage.TYPE_INT_ARGB,
            BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_BYTE_INDEXED})
    void leavesColorConversionToGetRgb(int type) {
        int[] pixels = {1, 2, 3, 4};
        assertFalse(ImagePixels.read(picture(type), 0, 0, 2, 2, pixels, 0, 2));
        assertArrayEquals(new int[]{1, 2, 3, 4}, pixels);
    }

    @Test
    void uploadFitsSmallImagesAndSplitsLargeImagesOnWholeRows() {
        BufferedImage image = picture(BufferedImage.TYPE_4BYTE_ABGR);
        int width = image.getWidth();
        int height = image.getHeight();
        int[] expected = image.getRGB(0, 0, width, height, null, 0, width);
        assertEquals(expected.length, ImagePixels.uploadLimit(1024, width, height));

        int rows = ImagePixels.uploadLimit(256, width, height) / width;
        int[] batch = new int[rows * width];
        int[] actual = new int[expected.length];
        assertTrue(rows > 0 && batch.length <= 256);
        for (int y = 0; y < height; y += rows) {
            int count = Math.min(rows, height - y);
            assertTrue(ImagePixels.read(image, 0, y, width, count, batch, 0, width));
            System.arraycopy(batch, 0, actual, y * width, count * width);
        }
        assertArrayEquals(expected, actual);
    }

    @Test
    void rejectsDimensionsThatBreakVanillaUploadProgress() {
        assertThrows(IllegalArgumentException.class, () -> ImagePixels.uploadLimit(16, 17, 1));
        assertThrows(ArithmeticException.class, () -> ImagePixels.uploadLimit(65536, 65536, 65536));
    }
}
