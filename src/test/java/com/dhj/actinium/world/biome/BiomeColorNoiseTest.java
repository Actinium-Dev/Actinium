package com.dhj.actinium.world.biome;

import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.world.biome.BiomeColorHelper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies tint noise continuity, channel preservation and resolver-specific configuration.
 */
class BiomeColorNoiseTest {
    private static final int[] SAMPLE_COORDINATES = {
        -12345, -17, -16, -15, -9, -8, -7, -1, 0, 1, 7, 8, 9, 15, 16, 17, 12345
    };

    @Test
    void samplesRemainDeterministicAndSmoothAcrossCellBoundaries() {
        float minimum = Float.POSITIVE_INFINITY;
        float maximum = Float.NEGATIVE_INFINITY;
        for (int x : SAMPLE_COORDINATES) {
            for (int z : SAMPLE_COORDINATES) {
                float value = BiomeColorNoise.sample((float) x, (float) z);
                assertFalse(Float.isNaN(value), "NaN at " + x + ", " + z);
                assertTrue(value >= -1.0F && value <= 1.0F, "Out of range at " + x + ", " + z + ": " + value);
                assertEquals(value, BiomeColorNoise.sample((float) x, (float) z), 0.0F);
                assertTrue(Math.abs(BiomeColorNoise.sample((float) x + 1.0F, (float) z) - value) < 0.6F,
                        "X step discontinuity at " + x + ", " + z);
                assertTrue(Math.abs(BiomeColorNoise.sample((float) x, (float) z + 1.0F) - value) < 0.6F,
                        "Z step discontinuity at " + x + ", " + z);
                minimum = Math.min(minimum, value);
                maximum = Math.max(maximum, value);
            }
        }
        assertTrue(minimum < 0.0F && maximum > 0.0F, "noise must contain both darkening and brightening samples");
    }

    @Test
    void applyPreservesTheAlphaByte() {
        int withoutAlpha = BiomeColorNoise.apply(0x00804020, 0.08F, 0.5F);
        assertEquals(0x00, withoutAlpha >>> 24);

        int withAlpha = BiomeColorNoise.apply(0xFF804020, 0.08F, -0.5F);
        assertEquals(0xFF, withAlpha >>> 24);
    }

    @Test
    void applyIsIdentityWhenAmplitudeIsZeroOrNoiseIsNull() {
        assertEquals(0x001A2B3C, BiomeColorNoise.apply(0x001A2B3C, 0.0F, 0.75F));
        assertEquals(0x001A2B3C, BiomeColorNoise.apply(0x001A2B3C, -0.1F, 0.75F));
        assertEquals(0xFF1A2B3C, BiomeColorNoise.apply(0xFF1A2B3C, 0.08F, 0.0F));
    }

    @Test
    void applyScalesAroundTheMeanInBothDirections() {
        int midGray = 0x00808080;
        int brightened = BiomeColorNoise.apply(midGray, 0.08F, 0.5F);
        int darkened = BiomeColorNoise.apply(midGray, 0.08F, -0.5F);

        assertEquals(133, brightened & 0xFF);
        assertEquals(123, darkened & 0xFF);
        assertTrue(brightened > midGray);
        assertTrue(darkened < midGray);
    }

    @Test
    void applyClampsSaturatedChannelsInsteadOfWrapping() {
        int result = BiomeColorNoise.apply(0x00FFFFFF, 0.08F, 0.9F);
        assertEquals(0x00FFFFFF, result);
    }

    @Test
    void applyForResolverRoutesToTheConfiguredIntensityPerResolver() {
        var quality = ActiniumRuntime.options().quality;
        boolean originalEnabled = quality.useBiomeColorNoise;
        float originalGrass = quality.biomeColorNoiseGrassIntensity;
        float originalFoliage = quality.biomeColorNoiseFoliageIntensity;
        float originalWater = quality.biomeColorNoiseWaterIntensity;
        quality.useBiomeColorNoise = true;
        quality.biomeColorNoiseGrassIntensity = 0.2F;
        quality.biomeColorNoiseFoliageIntensity = 0.4F;
        quality.biomeColorNoiseWaterIntensity = 0.6F;
        try {
            int x = 3141;
            int y = 64;
            int z = -2718;
            int color = 0x00808080;
            float noise = BiomeColorNoise.sample(x, z);
            assertEquals(BiomeColorNoise.apply(color, 0.2F, noise),
                BiomeColorNoise.applyForResolver(BiomeColorHelper.GRASS_COLOR, x, y, z, color));
            assertEquals(BiomeColorNoise.apply(color, 0.4F, noise),
                BiomeColorNoise.applyForResolver(BiomeColorHelper.FOLIAGE_COLOR, x, y, z, color));
            assertEquals(BiomeColorNoise.apply(color, 0.6F, noise),
                BiomeColorNoise.applyForResolver(BiomeColorHelper.WATER_COLOR, x, y, z, color));
        } finally {
            quality.useBiomeColorNoise = originalEnabled;
            quality.biomeColorNoiseGrassIntensity = originalGrass;
            quality.biomeColorNoiseFoliageIntensity = originalFoliage;
            quality.biomeColorNoiseWaterIntensity = originalWater;
        }
    }

    @Test
    void applyForResolverBypassesNoiseWhenDisabled() {
        var quality = ActiniumRuntime.options().quality;
        boolean original = quality.useBiomeColorNoise;
        quality.useBiomeColorNoise = false;
        try {
            assertEquals(0x00ABCDEF, BiomeColorNoise.applyForResolver(BiomeColorHelper.GRASS_COLOR, 123, 64, -456, 0x00ABCDEF));
        } finally {
            quality.useBiomeColorNoise = original;
        }
    }

    @Test
    void applyForResolverLeavesCustomResolversUntouched() {
        BiomeColorHelper.ColorResolver custom = (biome, pos) -> 0x00FF00AA;

        assertEquals(0x00FF00AA, BiomeColorNoise.applyForResolver(custom, 42, 64, -42, 0x00FF00AA));
    }
}
