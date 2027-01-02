package com.dhj.actinium.texture;

import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;

public final class ImagePixels {
    private ImagePixels() {}

    public static int uploadLimit(int capacity, int width, int height) {
        // Vanilla advances by whole rows and counts uploaded pixels in an int.
        if (width > capacity) throw new IllegalArgumentException("Image row exceeds upload capacity: " + width);
        return Math.min(capacity, Math.multiplyExact(width, height));
    }

    /** Returns false without touching the destination if getRGB must convert the color model. */
    public static boolean read(BufferedImage image, int x, int y, int width, int height, int[] out, int offset, int stride) {
        if (!(image.getColorModel() instanceof ComponentColorModel colors)
                || colors.getTransferType() != DataBuffer.TYPE_BYTE || colors.isAlphaPremultiplied()
                || !colors.getColorSpace().isCS_sRGB()) {
            return false;
        }
        int bands = colors.getNumComponents();
        for (int band = 0; band < bands; band++) {
            if (colors.getComponentSize(band) != 8) return false;
        }

        Raster raster = image.getRaster();
        byte[] row = new byte[width * bands];
        for (int j = 0; j < height; j++) {
            // Raster returns RGB(A) in band order even for BGR and ABGR storage.
            raster.getDataElements(x, y + j, width, 1, row);
            for (int i = 0, from = 0, to = offset + j * stride; i < width; i++, from += bands, to++) {
                int alpha = bands == 4 ? row[from + 3] & 255 : 255;
                out[to] = alpha << 24 | (row[from] & 255) << 16 | (row[from + 1] & 255) << 8 | (row[from + 2] & 255);
            }
        }
        return true;
    }
}
