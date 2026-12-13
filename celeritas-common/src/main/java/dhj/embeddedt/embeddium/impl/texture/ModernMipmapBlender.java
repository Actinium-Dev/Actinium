package dhj.embeddedt.embeddium.impl.texture;

import dhj.embeddedt.embeddium.api.util.ColorARGB;
import dhj.embeddedt.embeddium.impl.util.color.ColorSRGB;

/** Minecraft 26.2's 10-bit linear color filtering, adapted from Angelica. */
final class ModernMipmapBlender {
    private static final int[] LINEAR = new int[256];
    private static final float[] NORMALIZED_LINEAR = new float[256];
    private static final int[] SRGB = new int[1024];

    static {
        for (int i = 0; i < LINEAR.length; i++) {
            LINEAR[i] = Math.round(ColorSRGB.srgbToLinear(i) * 1023.0f);
            NORMALIZED_LINEAR[i] = LINEAR[i] / 1023.0f;
        }
        for (int i = 0; i < SRGB.length; i++) {
            float linear = i / 1023.0f;
            float srgb = linear >= 0.0031308f
                    ? (float) (1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055)
                    : 12.92f * linear;
            SRGB[i] = Math.round(srgb * 255.0f);
        }
    }

    private ModernMipmapBlender() {
    }

    static int blend(int a, int b, int c, int d, boolean foliage) {
        if (foliage) {
            a = ColorARGB.unpackAlpha(a) == 0 ? 0 : a;
            b = ColorARGB.unpackAlpha(b) == 0 ? 0 : b;
            c = ColorARGB.unpackAlpha(c) == 0 ? 0 : c;
            d = ColorARGB.unpackAlpha(d) == 0 ? 0 : d;
            return ColorARGB.pack(darkenedChannel(a, b, c, d, 16), darkenedChannel(a, b, c, d, 8),
                    darkenedChannel(a, b, c, d, 0), darkenedChannel(a, b, c, d, 24));
        }
        int alpha = (ColorARGB.unpackAlpha(a) + ColorARGB.unpackAlpha(b)
                + ColorARGB.unpackAlpha(c) + ColorARGB.unpackAlpha(d)) / 4;
        return ColorARGB.pack(meanChannel(a, b, c, d, 16), meanChannel(a, b, c, d, 8),
                meanChannel(a, b, c, d, 0), alpha);
    }

    private static int meanChannel(int a, int b, int c, int d, int shift) {
        int sum = LINEAR[(a >>> shift) & 255] + LINEAR[(b >>> shift) & 255]
                + LINEAR[(c >>> shift) & 255] + LINEAR[(d >>> shift) & 255];
        return SRGB[sum / 4];
    }

    // Vanilla accumulates normalized floats for leaves, which affects truncation at bin boundaries.
    private static int darkenedChannel(int a, int b, int c, int d, int shift) {
        float sum = NORMALIZED_LINEAR[(a >>> shift) & 255] + NORMALIZED_LINEAR[(b >>> shift) & 255]
                + NORMALIZED_LINEAR[(c >>> shift) & 255] + NORMALIZED_LINEAR[(d >>> shift) & 255];
        return SRGB[(int) (sum * 0.25f * 1023.0f)];
    }
}
