package com.dhj.actinium.world.biome;

import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import net.minecraft.world.biome.BiomeColorHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies when the biome cache applies tint noise and how it delegates resolver processing.
 */
class BiomeColorCacheNoiseTest {
    private final BiomeColorCache cache = new BiomeColorCache((x, y, z) -> null, 4);
    private final SodiumGameOptions.QualitySettings quality = ActiniumRuntime.options().quality;
    private boolean originalEnabled;
    private float originalGrass;
    private float originalFoliage;
    private float originalWater;

    @BeforeEach
    void configureNoise() {
        originalEnabled = quality.useBiomeColorNoise;
        originalGrass = quality.biomeColorNoiseGrassIntensity;
        originalFoliage = quality.biomeColorNoiseFoliageIntensity;
        originalWater = quality.biomeColorNoiseWaterIntensity;
        quality.useBiomeColorNoise = true;
        quality.biomeColorNoiseGrassIntensity = 0.2F;
        quality.biomeColorNoiseFoliageIntensity = 0.4F;
        quality.biomeColorNoiseWaterIntensity = 0.6F;
    }

    @AfterEach
    void restoreNoise() {
        quality.useBiomeColorNoise = originalEnabled;
        quality.biomeColorNoiseGrassIntensity = originalGrass;
        quality.biomeColorNoiseFoliageIntensity = originalFoliage;
        quality.biomeColorNoiseWaterIntensity = originalWater;
    }

    @Test
    void postProcessingRequiresAnEnabledPositiveIntensity() {
        assertTrue(cache.shouldPostProcessColors());
        quality.biomeColorNoiseGrassIntensity = 0.0F;
        quality.biomeColorNoiseFoliageIntensity = 0.0F;
        quality.biomeColorNoiseWaterIntensity = 0.0F;
        assertFalse(cache.shouldPostProcessColors());

        quality.biomeColorNoiseGrassIntensity = 0.2F;
        assertTrue(cache.shouldPostProcessColors());
        quality.biomeColorNoiseGrassIntensity = 0.0F;
        quality.biomeColorNoiseFoliageIntensity = 0.4F;
        assertTrue(cache.shouldPostProcessColors());
        quality.biomeColorNoiseFoliageIntensity = 0.0F;
        quality.biomeColorNoiseWaterIntensity = 0.6F;
        assertTrue(cache.shouldPostProcessColors());

        quality.useBiomeColorNoise = false;
        assertFalse(cache.shouldPostProcessColors());
    }

    @Test
    void postProcessColorMatchesTheEngineDispatchForEveryVanillaResolver() {
        int x = 3141;
        int y = 64;
        int z = -2718;

        assertEquals(BiomeColorNoise.applyForResolver(BiomeColorHelper.GRASS_COLOR, x, y, z, 0x0079C05A),
                cache.postProcessColor(BiomeColorHelper.GRASS_COLOR, x, y, z, 0x0079C05A));
        assertEquals(BiomeColorNoise.applyForResolver(BiomeColorHelper.FOLIAGE_COLOR, x, y, z, 0x00565E31),
                cache.postProcessColor(BiomeColorHelper.FOLIAGE_COLOR, x, y, z, 0x00565E31));
        assertEquals(BiomeColorNoise.applyForResolver(BiomeColorHelper.WATER_COLOR, x, y, z, 0x003F76E4),
                cache.postProcessColor(BiomeColorHelper.WATER_COLOR, x, y, z, 0x003F76E4));
    }

    @Test
    void postProcessColorIsIdentityWhenFeatureDisabled() {
        quality.useBiomeColorNoise = false;
        assertEquals(0x00ABCDEF,
            cache.postProcessColor(BiomeColorHelper.GRASS_COLOR, 123, 64, -456, 0x00ABCDEF));
    }

    @Test
    void postProcessColorLeavesUnknownResolversUntouched() {
        BiomeColorHelper.ColorResolver custom = (biome, pos) -> 0x00FF00AA;

        assertEquals(0x00FF00AA, cache.postProcessColor(custom, 42, 64, -42, 0x00FF00AA));
    }
}
