package net.coderbot.iris.uniforms;

import net.coderbot.iris.gl.shader.StandardMacros;
import net.coderbot.iris.parsing.BiomeCategories;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.preprocessor.PropertiesPreprocessor;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class BiomeUniformsTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        Bootstrap.register();
    }

    @Test
    void mapsWarmRainyBiomeToRain() {
        Biome biome = biome(new Biome.BiomeProperties("Rainy")
            .setTemperature(0.8F)
            .setRainfall(0.9F));

        assertEquals(1, BiomeUniforms.getBiomePrecipitation(biome, new BlockPos(0, 64, 0)));
    }

    @Test
    void mapsColdSnowyBiomeToSnow() {
        Biome biome = biome(new Biome.BiomeProperties("Snowy")
            .setTemperature(-0.2F)
            .setRainfall(0.5F)
            .setSnowEnabled());

        assertEquals(2, BiomeUniforms.getBiomePrecipitation(biome, new BlockPos(0, 64, 0)));
    }

    @Test
    void mapsDryBiomeToNoPrecipitation() {
        Biome biome = biome(new Biome.BiomeProperties("Desert")
            .setTemperature(2.0F)
            .setRainfall(0.0F)
            .setRainDisabled());

        assertEquals(0, BiomeUniforms.getBiomePrecipitation(biome, new BlockPos(0, 64, 0)));
    }

    @Test
    void distinguishesRainAndSnowByPositionWithinTheSameBiome() {
        Biome biome = biome(new Biome.BiomeProperties("Cool")
            .setTemperature(0.2F)
            .setRainfall(0.5F));

        assertEquals(1, BiomeUniforms.getBiomePrecipitation(biome, new BlockPos(0, 64, 0)));
        assertEquals(2, BiomeUniforms.getBiomePrecipitation(biome, new BlockPos(0, 240, 0)));
    }

    @Test
    void detectsSwampCategoryFromName() {
        Biome biome = biome(new Biome.BiomeProperties("Swampland")
            .setTemperature(0.8F)
            .setRainfall(0.9F));

        assertEquals(BiomeCategories.SWAMP.ordinal(), BiomeUniforms.getBiomeCategory(biome));
    }

    @Test
    void exposesDefaultTemperature() {
        Biome biome = biome(new Biome.BiomeProperties("Temperate")
            .setTemperature(0.7F)
            .setRainfall(0.5F));

        assertEquals(0.7F, BiomeUniforms.getBiomeTemperature(biome));
    }

    @Test
    void resolvesModernBiomeConditionsUsingTheRegisteredLegacyBiome() throws IOException {
        List<StringPair> defines = StandardMacros.getVanillaBiomeDefines().entrySet().stream()
            .map(entry -> new StringPair(entry.getKey(), entry.getValue())).toList();
        String conditions = """
            #if defined(BIOME_MANGROVE_SWAMP) && defined(BIOME_DARK_FOREST) && defined(BIOME_CHERRY_GROVE)
            #if BIOME_MANGROVE_SWAMP != BIOME_CHERRY_GROVE && BIOME_MANGROVE_SWAMP < -1 && !defined(BIOME_MANGROVE_SWAM)
            forest.id=BIOME_DARK_FOREST
            spikes.id=BIOME_ICE_SPIKES
            nether.id=BIOME_NETHER_WASTES
            legacy.snow.id=BIOME_ICE_MOUNTAINS
            #endif
            #endif
            """;
        Properties resolved = new Properties();
        resolved.load(new StringReader(PropertiesPreprocessor.preprocessSource(conditions, defines)));
        assertEquals(String.valueOf(Biome.getIdForBiome(Biomes.ROOFED_FOREST)), resolved.getProperty("forest.id"));
        assertEquals(String.valueOf(Biome.getIdForBiome(Biomes.MUTATED_ICE_FLATS)), resolved.getProperty("spikes.id"));
        assertEquals(String.valueOf(Biome.getIdForBiome(Biomes.HELL)), resolved.getProperty("nether.id"));
        assertEquals(String.valueOf(Biome.getIdForBiome(Biomes.ICE_MOUNTAINS)), resolved.getProperty("legacy.snow.id"));
    }

    @Test
    void mergesSnowMountainsForModernPacksAndKeepsTheRegistryIdForLegacyPacks() {
        assertEquals(Biome.getIdForBiome(Biomes.ICE_MOUNTAINS), BiomeUniforms.getBiomeId(Biomes.ICE_MOUNTAINS, true));
        assertEquals(StandardMacros.getVanillaBiomeDefines().get("BIOME_SNOWY_PLAINS"),
            Integer.toString(BiomeUniforms.getBiomeId(Biomes.ICE_MOUNTAINS, false)));
    }

    @Test
    void mergesSpruceTaigaHillsIntoTheModernSpruceTaiga() {
        assertSame(Biomes.MUTATED_REDWOOD_TAIGA, VanillaBiomeList.getMergedBiome(Biomes.MUTATED_REDWOOD_TAIGA_HILLS));
    }

    @Test
    void retainsTheModBiomeEvenWhenItIsNamedAfterAVanillaVariant() {
        Biome biome = biome(new Biome.BiomeProperties("Ice Mountains").setSnowEnabled());
        biome.setRegistryName("actinium_test", "ice_mountains");

        assertSame(biome, VanillaBiomeList.getMergedBiome(biome));
    }

    @Test
    void biomeCacheTracksHeightAndWorldWithinTheSameTick() {
        WorldClient firstWorld = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        WorldClient secondWorld = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        BlockPos surface = new BlockPos(20, 80, 40);
        BlockPos underground = new BlockPos(20, 20, 40);
        when(firstWorld.getBiome(surface)).thenReturn(Biomes.PLAINS);
        when(firstWorld.getBiome(underground)).thenReturn(Biomes.ICE_PLAINS);
        when(secondWorld.getBiome(underground)).thenReturn(Biomes.DESERT);

        assertSame(Biomes.PLAINS, BiomeUniforms.getCachedBiome(firstWorld, 20, 80, 40));
        assertSame(Biomes.PLAINS, BiomeUniforms.getCachedBiome(firstWorld, 20, 80, 40));
        verify(firstWorld).getBiome(surface);
        assertSame(Biomes.ICE_PLAINS, BiomeUniforms.getCachedBiome(firstWorld, 20, 20, 40));
        assertSame(Biomes.DESERT, BiomeUniforms.getCachedBiome(secondWorld, 20, 20, 40));
    }

    private static Biome biome(Biome.BiomeProperties properties) {
        return new TestBiome(properties);
    }

    private static final class TestBiome extends Biome {
        TestBiome(Biome.BiomeProperties properties) {
            super(properties);
        }
    }
}
