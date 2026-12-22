package dhj.embeddedt.embeddium.impl.texture;

import dhj.embeddedt.embeddium.api.util.ColorARGB;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.util.color.ColorSRGB;
import it.unimi.dsi.fastutil.ints.IntArrays;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * Block sprite hole filling and downsampling adapted from Celeritas's mipmap strategies.
 * Pixels use packed colors with alpha in the high byte.
 */
public enum MipmapStrategy {
    DEFAULT,
    FOLIAGE;

    private static final float ALPHA_CUTOFF = AlphaCutoffParameter.HALF.cutoff();
    private static final int SCALE_SEARCH_STEPS = 5;
    private static final float MAX_ALPHA_SCALE = 4.0f;
    private static final float ALPHA_BIAS = 0.025f;
    private static final int COVERAGE_SAMPLES_PER_AXIS = 4;

    /** Selects foliage only for leaf sprites whose frames use binary alpha. */
    public static MipmapStrategy choose(String path, SpriteTransparencyLevel transparency) {
        return transparency == SpriteTransparencyLevel.TRANSPARENT && isLeafSprite(path) ? FOLIAGE : DEFAULT;
    }

    /** Leaf names also identify translucent leaves that use the loader's regular blend. */
    public static boolean isLeafSprite(String path) {
        return path.indexOf("leaves", path.lastIndexOf('/') + 1) >= 0;
    }

    /** Assigns an RGB color to fully transparent pixels so filtering does not introduce black fringes. */
    public void fillHoles(int[] pixels, int width) {
        boolean hasHole = false;
        boolean hasVisible = false;
        for (int color : pixels) {
            if (ColorARGB.unpackAlpha(color) == 0) {
                hasHole = true;
            } else {
                hasVisible = true;
            }
            if (hasHole && hasVisible) {
                break;
            }
        }
        if (!hasHole || !hasVisible) {
            return;
        }

        int fill = this == FOLIAGE ? darkFill(pixels, width) : averageFill(pixels);
        for (int i = 0; i < pixels.length; i++) {
            if (ColorARGB.unpackAlpha(pixels[i]) == 0) {
                pixels[i] = fill;
            }
        }
    }

    private static int averageFill(int[] pixels) {
        float r = 0.0f, g = 0.0f, b = 0.0f;
        float weightSum = 0.0f;
        for (int color : pixels) {
            int weight = ColorARGB.unpackAlpha(color);
            if (weight != 0) {
                r += ColorSRGB.srgbToLinear(ColorARGB.unpackRed(color)) * weight;
                g += ColorSRGB.srgbToLinear(ColorARGB.unpackGreen(color)) * weight;
                b += ColorSRGB.srgbToLinear(ColorARGB.unpackBlue(color)) * weight;
                weightSum += weight;
            }
        }
        return ColorSRGB.linearToSrgb(r / weightSum, g / weightSum, b / weightSum, 0);
    }

    private static int darkFill(int[] pixels, int width) {
        int darkest = 0;
        int minBrightness = Integer.MAX_VALUE;
        // Column order matches the source strategy's tie break.
        for (int x = 0; x < width; x++) {
            for (int i = x; i < pixels.length; i += width) {
                int color = pixels[i];
                if (ColorARGB.unpackAlpha(color) != 0) {
                    int brightness = ColorARGB.unpackRed(color) + ColorARGB.unpackGreen(color) + ColorARGB.unpackBlue(color);
                    if (brightness < minBrightness) {
                        minBrightness = brightness;
                        darkest = color;
                    }
                }
            }
        }
        return ColorARGB.pack(3 * ColorARGB.unpackRed(darkest) / 4, 3 * ColorARGB.unpackGreen(darkest) / 4,
                3 * ColorARGB.unpackBlue(darkest) / 4, 0);
    }

    /**
     * Generates missing foliage levels using base-level coverage, keeping any supplied levels intact.
     * Returns null when the loader should generate the chain.
     */
    public int @Nullable [][] generate(int[][] frame, int width, int levels) {
        return generate(frame, width, levels, false);
    }

    public int @Nullable [][] generate(int[][] frame, int width, int levels, boolean translucentBlock) {
        if ((this != FOLIAGE && !translucentBlock) || levels <= 0 || levels > 30
                || width <= 0 || (width >> levels) == 0 || frame.length == 0 || frame[0] == null) {
            return null;
        }
        int height = frame[0].length / width;
        if ((height >> levels) == 0) {
            return null;
        }
        return generateMissing(frame, width, levels, false, this == FOLIAGE);
    }

    /**
     * Returns levels zero through {@code levels}, preserving authored mips and preparing cutout RGB
     * in place only for blocks without authored mips.
     */
    public int[][] generateModern(int[][] frame, int width, int levels, boolean cutout, boolean item) {
        boolean hasProvidedMips = false;
        boolean complete = frame.length > levels;
        for (int level = 1; level < frame.length; level++) {
            if (frame[level] != null) {
                hasProvidedMips = true;
            } else if (level <= levels) {
                complete = false;
            }
        }
        if (!item && !hasProvidedMips) {
            if (this == FOLIAGE) {
                fillHoles(frame[0], width);
            } else if (cutout) {
                fillNearest(frame[0], width);
            }
        }
        if (complete) {
            return frame.length == levels + 1 ? frame : Arrays.copyOf(frame, levels + 1);
        }
        return generateMissing(frame, width, levels, true, this == FOLIAGE || cutout);
    }

    private static void fillNearest(int[] pixels, int width) {
        int[] queue = new int[pixels.length];
        int tail = 0;
        // Seed in column order to match vanilla's tie break for equidistant colors.
        for (int x = 0; x < width; x++) {
            for (int i = x; i < pixels.length; i += width) {
                if (ColorARGB.unpackAlpha(pixels[i]) != 0) {
                    queue[tail++] = i;
                }
            }
        }
        if (tail == 0) {
            Arrays.fill(pixels, 0);
            return;
        }
        if (tail == pixels.length) {
            return;
        }

        // Borrow the source alpha as a visited flag, then clear it only on newly filled texels.
        int firstHole = tail;
        for (int head = 0; head < tail; head++) {
            int i = queue[head];
            int x = i % width;
            if (x + 1 < width && ColorARGB.unpackAlpha(pixels[i + 1]) == 0) {
                pixels[i + 1] = pixels[i];
                queue[tail++] = i + 1;
            }
            if (x > 0 && ColorARGB.unpackAlpha(pixels[i - 1]) == 0) {
                pixels[i - 1] = pixels[i];
                queue[tail++] = i - 1;
            }
            if (i + width < pixels.length && ColorARGB.unpackAlpha(pixels[i + width]) == 0) {
                pixels[i + width] = pixels[i];
                queue[tail++] = i + width;
            }
            if (i >= width && ColorARGB.unpackAlpha(pixels[i - width]) == 0) {
                pixels[i - width] = pixels[i];
                queue[tail++] = i - width;
            }
        }
        for (int j = firstHole; j < tail; j++) {
            int i = queue[j];
            pixels[i] = ColorARGB.withAlpha(pixels[i], 0);
        }
    }

    private int[][] generateMissing(int[][] frame, int width, int levels, boolean modern, boolean cutout) {
        int[][] result = Arrays.copyOf(frame, levels + 1);
        int height = frame[0].length / width;
        float target = cutout && width > 1 && height > 1 ? coverage(frame[0], width, height, 1.0f) : 0.0f;
        int stride = width;
        for (int level = 1; level <= levels; level++, stride >>= 1) {
            if (result[level] != null) {
                continue;
            }
            int[] previous = result[level - 1];
            int levelWidth = stride >> 1;
            int levelHeight = levelWidth == 0 ? 0 : (previous.length / stride) >> 1;
            if (levelHeight == 0) {
                result[level] = IntArrays.EMPTY_ARRAY;
                continue;
            }
            int[] pixels = new int[levelWidth * levelHeight];
            for (int y = 0; y < levelHeight; y++) {
                for (int x = 0; x < levelWidth; x++) {
                    int i = 2 * (y * stride + x);
                    int a = previous[i], b = previous[i + 1];
                    int c = previous[i + stride], d = previous[i + stride + 1];
                    pixels[y * levelWidth + x] = modern
                            ? ModernMipmapBlender.blend(a, b, c, d, this == FOLIAGE)
                            : cutout ? darkenedAverage(a, b, c, d) : translucentAverage(a, b, c, d);
                }
            }
            if (cutout) {
                scaleAlphaToCoverage(pixels, levelWidth, levelHeight, target);
            }
            result[level] = pixels;
        }
        return result;
    }

    /**
     * Blends in linear color space, weighting RGB by alpha and averaging alpha separately.
     * Based on Iris's MixinMipmapGenerator.
     */
    public static int blend(int c00, int c10, int c01, int c11) {
        // Blending across each row first preserves the color of grass side overlays.
        return weightedAverage(weightedAverage(c00, c10), weightedAverage(c01, c11));
    }

    private static int weightedAverage(int a, int b) {
        int alphaA = ColorARGB.unpackAlpha(a);
        int alphaB = ColorARGB.unpackAlpha(b);
        if (alphaA == alphaB) {
            return averageRgb(a, b, alphaA, 0.5f, 0.5f);
        }
        if (alphaA == 0) {
            return ColorARGB.withAlpha(b, alphaB >> 1);
        }
        if (alphaB == 0) {
            return ColorARGB.withAlpha(a, alphaA >> 1);
        }
        float scale = 1.0f / (alphaA + alphaB);
        return averageRgb(a, b, (alphaA + alphaB) >> 1, alphaA * scale, alphaB * scale);
    }

    private static int averageRgb(int a, int b, int alpha, float weightA, float weightB) {
        return ColorSRGB.linearToSrgb(
                ColorSRGB.srgbToLinear(ColorARGB.unpackRed(a)) * weightA + ColorSRGB.srgbToLinear(ColorARGB.unpackRed(b)) * weightB,
                ColorSRGB.srgbToLinear(ColorARGB.unpackGreen(a)) * weightA + ColorSRGB.srgbToLinear(ColorARGB.unpackGreen(b)) * weightB,
                ColorSRGB.srgbToLinear(ColorARGB.unpackBlue(a)) * weightA + ColorSRGB.srgbToLinear(ColorARGB.unpackBlue(b)) * weightB,
                alpha);
    }

    // Pairwise truncation can remove faint marks and makes a rotated pane average differently.
    // Accumulate all four weights before rounding, retaining the RGB fill inside transparent holes.
    private static int translucentAverage(int a, int b, int c, int d) {
        if (a == b && a == c && a == d) return a;
        int sum = (a >>> 24) + (b >>> 24) + (c >>> 24) + (d >>> 24);
        if (sum == 0) return blend(a, b, c, d);
        int alpha = (sum + 2) >>> 2;
        if ((((a ^ b) | (a ^ c) | (a ^ d)) & 0xFFFFFF) == 0) return ColorARGB.withAlpha(a, alpha);
        float scale = 1.0f / sum;
        return ColorSRGB.linearToSrgb(weightedChannel(a, b, c, d, 16) * scale,
                weightedChannel(a, b, c, d, 8) * scale, weightedChannel(a, b, c, d, 0) * scale, alpha);
    }

    private static float weightedChannel(int a, int b, int c, int d, int shift) {
        return ColorSRGB.srgbToLinear(a >>> shift) * (a >>> 24) + ColorSRGB.srgbToLinear(b >>> shift) * (b >>> 24)
                + ColorSRGB.srgbToLinear(c >>> shift) * (c >>> 24) + ColorSRGB.srgbToLinear(d >>> shift) * (d >>> 24);
    }

    private static int darkenedAverage(int a, int b, int c, int d) {
        // Transparent texels count as black here, independently of their RGB fill for sampling.
        a = ColorARGB.unpackAlpha(a) == 0 ? 0 : a;
        b = ColorARGB.unpackAlpha(b) == 0 ? 0 : b;
        c = ColorARGB.unpackAlpha(c) == 0 ? 0 : c;
        d = ColorARGB.unpackAlpha(d) == 0 ? 0 : d;
        return ColorARGB.pack(darkenedChannel(a, b, c, d, 16), darkenedChannel(a, b, c, d, 8),
                darkenedChannel(a, b, c, d, 0), darkenedChannel(a, b, c, d, 24));
    }

    private static int darkenedChannel(int a, int b, int c, int d, int shift) {
        return ColorSRGB.linearToSrgb((ColorSRGB.srgbToLinear(a >>> shift) + ColorSRGB.srgbToLinear(b >>> shift)
                + ColorSRGB.srgbToLinear(c >>> shift) + ColorSRGB.srgbToLinear(d >>> shift)) * 0.25f);
    }

    private static float coverage(int[] pixels, int width, int height, float scale) {
        int passing = 0;
        for (int y = 0; y < height - 1; y++) {
            for (int x = 0; x < width - 1; x++) {
                int i = y * width + x;
                float a00 = scaledAlpha(pixels[i], scale);
                float a10 = scaledAlpha(pixels[i + 1], scale);
                float a01 = scaledAlpha(pixels[i + width], scale);
                float a11 = scaledAlpha(pixels[i + width + 1], scale);
                for (int sy = 0; sy < COVERAGE_SAMPLES_PER_AXIS; sy++) {
                    float fy = (sy + 0.5f) / COVERAGE_SAMPLES_PER_AXIS;
                    for (int sx = 0; sx < COVERAGE_SAMPLES_PER_AXIS; sx++) {
                        float fx = (sx + 0.5f) / COVERAGE_SAMPLES_PER_AXIS;
                        float alpha = a00 * (1.0f - fx) * (1.0f - fy) + a10 * fx * (1.0f - fy)
                                + a01 * (1.0f - fx) * fy + a11 * fx * fy;
                        if (alpha > ALPHA_CUTOFF) {
                            passing++;
                        }
                    }
                }
            }
        }
        return passing / ((float) (width - 1) * (height - 1) * COVERAGE_SAMPLES_PER_AXIS * COVERAGE_SAMPLES_PER_AXIS);
    }

    private static void scaleAlphaToCoverage(int[] pixels, int width, int height, float target) {
        float bestScale = 1.0f;
        // A one-texel axis has no bilinear cells to measure.
        if (width > 1 && height > 1) {
            float low = 0.0f, high = MAX_ALPHA_SCALE;
            float scale = 1.0f;
            float bestError = Float.MAX_VALUE;
            for (int step = 0; step < SCALE_SEARCH_STEPS; step++) {
                float current = coverage(pixels, width, height, scale);
                float error = Math.abs(current - target);
                if (error < bestError) {
                    bestError = error;
                    bestScale = scale;
                }
                if (current < target) {
                    low = scale;
                } else if (current > target) {
                    high = scale;
                } else {
                    break;
                }
                scale = (low + high) * 0.5f;
            }
        }
        for (int i = 0; i < pixels.length; i++) {
            float alpha = Math.min(scaledAlpha(pixels[i], bestScale) + ALPHA_BIAS, 1.0f);
            pixels[i] = ColorARGB.withAlpha(pixels[i], (int) (alpha * 255.0f));
        }
    }

    private static float scaledAlpha(int color, float scale) {
        return Math.min(ColorARGB.unpackAlpha(color) / 255.0f * scale, 1.0f);
    }
}
