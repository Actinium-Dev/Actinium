package com.dhj.actinium.world.biome;

import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeColorHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BiomeColorCacheNoiseTest {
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
    void noiseUsesTheNewSnapshotAndEachResolversOwnIntensity() {
        var resolvers = new BiomeColorHelper.ColorResolver[] {
                BiomeColorHelper.GRASS_COLOR, BiomeColorHelper.FOLIAGE_COLOR, BiomeColorHelper.WATER_COLOR,
                (biome, pos) -> 0
        };
        for (int radius : new int[] {0, 4, 14}) {
            var cache = new BiomeColorCache((x, y, z) -> null, radius) {
                @Override
                protected int resolveColor(BiomeColorHelper.ColorResolver resolver, Biome biome, int x, int y, int z) {
                    return 0x00798150 + y;
                }
            };
            for (var section : new SectionPos[] {new SectionPos(-3, 4, 7), new SectionPos(19, 4, -5)}) {
                cache.update(section);
                for (int y : new int[] {section.minY(), section.maxY()}) {
                    for (int z = section.minZ() - 2; z <= section.maxZ() + 2; z++) {
                        for (int x = section.minX() - 2; x <= section.maxX() + 2; x++) {
                            for (var resolver : resolvers) {
                                int expected = BiomeColorNoise.applyForResolver(resolver, x, y, z, 0x00798150 + y);
                                assertEquals(expected, cache.getColor(resolver, x, y, z));
                                assertEquals(expected, cache.getColor(resolver, x, y, z));
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void disabledResolversSkipPostProcessingEvenWhenOtherIntensitiesArePositive() {
        var cache = new BiomeColorCache((x, y, z) -> null, 2) {
            int calls;

            @Override
            protected int resolveColor(BiomeColorHelper.ColorResolver resolver, Biome biome, int x, int y, int z) {
                return 0x00708090;
            }

            @Override
            protected int postProcessColor(BiomeColorHelper.ColorResolver resolver, int x, int y, int z, int color) {
                calls++;
                return super.postProcessColor(resolver, x, y, z, color);
            }
        };
        var section = new SectionPos(0, 4, 0);
        quality.biomeColorNoiseGrassIntensity = 0;
        cache.update(section);
        assertEquals(0x00708090, cache.getColor(BiomeColorHelper.GRASS_COLOR, 1, 64, 2));
        assertEquals(0, cache.calls);
        cache.getColor(BiomeColorHelper.WATER_COLOR, 1, 64, 2);
        cache.getColor(BiomeColorHelper.WATER_COLOR, 1, 64, 2);
        assertEquals(1, cache.calls);
        quality.useBiomeColorNoise = false;
        cache.update(section);
        assertEquals(0x00708090, cache.getColor(BiomeColorHelper.WATER_COLOR, 1, 64, 2));
        assertEquals(1, cache.calls);
    }
}
