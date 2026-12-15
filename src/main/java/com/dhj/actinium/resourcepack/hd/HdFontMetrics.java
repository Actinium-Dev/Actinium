package com.dhj.actinium.resourcepack.hd;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Loads Unicode glyph widths and measures bitmap font atlases. */
public final class HdFontMetrics {
    private HdFontMetrics() {}

    /** Completes short reads without retrying zero-byte reads from placeholder fonts such as Xaero's. */
    public static int completeUnicodeWidths(InputStream input, byte[] widths, int bytesRead) throws IOException {
        while (bytesRead > 0 && bytesRead < widths.length) {
            int count = input.read(widths, bytesRead, widths.length - bytesRead);
            if (count <= 0) break;
            bytesRead += count;
        }
        return bytesRead;
    }

    static Map<Integer, Float> measure(BufferedImage image) {
        int w = image.getWidth() / 16, h = image.getHeight() / 16;
        if (w == 0 || h == 0 || image.getWidth() % 16 != 0 || image.getHeight() % 16 != 0) {
            throw new IllegalArgumentException("Expected a 16 by 16 font grid");
        }
        Map<Integer, Float> widths = new HashMap<>();
        for (int glyph = 0; glyph < 256; glyph++) {
            int left = glyph % 16 * w, top = glyph / 16 * h;
            int extent = 0;
            for (int y = 0; y < h; y++) {
                for (int x = w - 1; x >= extent; x--) {
                    if (image.getRGB(left + x, top + y) >>> 24 > 16) extent = x + 1;
                }
            }
            float advance = 1 + extent * 8F / w;
            widths.put(glyph, advance);
        }
        float scale = image.getWidth() / 128F;
        int spaceEnd = (int) ((w <= 8 ? 2F : 1.5F) * scale);
        widths.put(32, (spaceEnd + 1) / scale + 1);
        return widths;
    }
}
