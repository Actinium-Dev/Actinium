package com.dhj.actinium.resourcepack.color;

import net.minecraft.world.DimensionType;

import java.awt.image.BufferedImage;

/** Immutable sunlight and torchlight ramps, optionally including night vision. */
final class LightmapPalette {
    private final int width;
    private final boolean optifine;
    private final boolean hasNightVision;
    private final int[] pixels;

    LightmapPalette(BufferedImage image, boolean optifine) {
        this.optifine = optifine;
        width = image.getWidth();
        int height = image.getHeight();
        if (height < 32 || (!optifine && height != 32 && height != 64)) {
            throw new IllegalArgumentException("Unsupported lightmap height: " + height);
        }
        hasNightVision = height >= 64;
        pixels = image.getRGB(0, 0, width, height, null, 0, width);
    }

    private float channel(int row, float column, int shift) {
        float x = clamp(column) * (width - 1);
        int left = (int) x;
        int start = row * width;
        return lerp((pixels[start + left] >> shift) & 255,
                (pixels[start + Math.min(left + 1, width - 1)] >> shift) & 255, x - left) / 255;
    }

    private float mix(int sky, int block, float sun, float flicker, int shift, int rowOffset) {
        return clamp(channel(sky + rowOffset, sun, shift) + channel(block + rowOffset + 16, flicker, shift));
    }

    private boolean canRender(float nightVision) {
        return !optifine || (width >= 16 && (nightVision <= 0 || hasNightVision));
    }

    void render(int[] out, float sun, float flicker, float nightVision, float gamma) {
        if (!canRender(nightVision)) return;
        int rowOffset = optifine && nightVision > 0 ? 32 : 0;
        for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                float r = mix(sky, block, sun, flicker, 16, rowOffset);
                float g = mix(sky, block, sun, flicker, 8, rowOffset);
                float b = mix(sky, block, sun, flicker, 0, rowOffset);
                if (!optifine && nightVision > 0) {
                    if (hasNightVision) {
                        r = lerp(r, mix(sky, block, sun, flicker, 16, 32), nightVision);
                        g = lerp(g, mix(sky, block, sun, flicker, 8, 32), nightVision);
                        b = lerp(b, mix(sky, block, sun, flicker, 0, 32), nightVision);
                    } else {
                        float max = Math.max(r, Math.max(g, b));
                        if (max > 0) {
                            float scale = lerp(1, 1 / max, nightVision);
                            r *= scale;
                            g *= scale;
                            b *= scale;
                        }
                    }
                }
                out[sky * 16 + block] = 0xff000000 | gamma(r, gamma) << 16 | gamma(g, gamma) << 8 | gamma(b, gamma);
            }
        }
    }

    private static int gamma(float value, float gamma) {
        float inverse = 1 - value;
        return (int) (255 * clamp(lerp(value, 1 - inverse * inverse * inverse * inverse, gamma)));
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }

    private static float lerp(float from, float to, float delta) {
        return from + (to - from) * delta;
    }

    record Weather(LightmapPalette clear, LightmapPalette rain, LightmapPalette thunder) {
        private static final float MIN_WEIGHT = 1.0e-4f;

        void render(DimensionType dimension, int[] out, float sun, float torch, float vision, float gamma, float rainStrength, float thunderStrength) {
            if (dimension == DimensionType.NETHER || dimension == DimensionType.THE_END
                    || rainStrength <= MIN_WEIGHT || (rain == null && thunder == null)) {
                clear.render(out, sun, torch, vision, gamma);
                return;
            }
            // Undo the rain scaling applied by World#getThunderStrength before weighting the weather ramps.
            float thunderWeight = thunderStrength / rainStrength;
            float rainWeight = rainStrength - thunderWeight;
            float clearWeight = 1 - rainStrength;
            LightmapPalette wet = rain == null ? clear : rain;
            LightmapPalette storm = thunder == null ? wet : thunder;
            clearWeight = clearWeight > MIN_WEIGHT && clear.canRender(vision) ? clearWeight : 0;
            rainWeight = rainWeight > MIN_WEIGHT && wet.canRender(vision) ? rainWeight : 0;
            thunderWeight = thunderWeight > MIN_WEIGHT && storm.canRender(vision) ? thunderWeight : 0;
            int count = (clearWeight > 0 ? 1 : 0) + (rainWeight > 0 ? 1 : 0) + (thunderWeight > 0 ? 1 : 0);
            if (count == 0) return;
            if (count == 1) {
                (clearWeight > 0 ? clear : rainWeight > 0 ? wet : storm).render(out, sun, torch, vision, gamma);
                return;
            }
            if (clearWeight > 0) clear.render(out, sun, torch, vision, gamma);
            int[] rainPixels = new int[out.length];
            int[] thunderPixels = new int[out.length];
            if (rainWeight > 0) wet.render(rainPixels, sun, torch, vision, gamma);
            if (thunderWeight > 0) storm.render(thunderPixels, sun, torch, vision, gamma);
            for (int i = 0; i < out.length; i++) {
                int color = 0xff000000;
                for (int shift = 0; shift < 24; shift += 8) {
                    int channel = (int) (((out[i] >> shift) & 255) * clearWeight
                            + ((rainPixels[i] >> shift) & 255) * rainWeight
                            + ((thunderPixels[i] >> shift) & 255) * thunderWeight);
                    color |= Math.min(255, channel) << shift;
                }
                out[i] = color;
            }
        }
    }
}
