package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.gl.shader.StandardMacros;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.parsing.BiomeCategories;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.preprocessor.PropertiesPreprocessor;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.registry.RegistryNamespaced;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.common.BiomeDictionary;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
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
    void backportedBiomeTypesOverrideConflictingDisplayNames() {
        var registry = new RegistryNamespaced<ResourceLocation, Biome>();
        var meadow = register(registry, 53, "cavesnotcliffs:meadow", "Meadow");
        var slopes = register(registry, 54, "cavesnotcliffs:snowy_slopes", "Snowy Slopes");
        var crimson = register(registry, 55, "nb:crimson_forest", "Crimson Forest");
        try (var dictionary = mockStatic(BiomeDictionary.class)) {
            for (var biome : List.of(meadow, slopes, crimson)) {
                dictionary.when(() -> BiomeDictionary.hasAnyType(biome)).thenReturn(true);
            }
            dictionary.when(() -> BiomeDictionary.getTypes(meadow)).thenReturn(Set.of(BiomeDictionary.Type.MOUNTAIN));
            dictionary.when(() -> BiomeDictionary.getTypes(slopes)).thenReturn(Set.of(BiomeDictionary.Type.MOUNTAIN, BiomeDictionary.Type.SNOWY));
            dictionary.when(() -> BiomeDictionary.getTypes(crimson)).thenReturn(Set.of(BiomeDictionary.Type.NETHER, BiomeDictionary.Type.FOREST));
            assertEquals(BiomeCategories.MOUNTAIN.ordinal(), BiomeUniforms.getBiomeCategory(meadow));
            assertEquals(BiomeCategories.MOUNTAIN.ordinal(), BiomeUniforms.getBiomeCategory(slopes));
            assertEquals(BiomeCategories.NETHER.ordinal(), BiomeUniforms.getBiomeCategory(crimson));
        }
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
            #if BIOME_MANGROVE_SWAMP == -1 && BIOME_CHERRY_GROVE == -1 && !defined(BIOME_MANGROVE_SWAM)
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
    void absentBiomesDoNotChangeWhichLegacyBiomesMatchAMixedCondition() throws IOException {
        var defines = StandardMacros.getVanillaBiomeDefines().entrySet().stream()
            .map(entry -> new StringPair(entry.getKey(), entry.getValue())).toList();
        var properties = new Properties();
        properties.load(new StringReader(PropertiesPreprocessor.preprocessSource(
            "uniform.float.blend=if(in(biome, BIOME_PLAINS, BIOME_DAPPLED_FOREST, BIOME_SULFUR_CAVES, BIOME_ICE_CAVES), 1, 0)\n", defines)));
        var builder = new CustomUniforms.Builder();
        builder.addVariable("float", "blend", properties.getProperty("uniform.float.blend"), true);
        var ids = new VanillaBiomeList(defines);
        var biome = new AtomicInteger(ids.getBiomeId(null, false));
        var uniforms = builder.build(inputs -> inputs.uniform1i(UniformUpdateFrequency.PER_TICK, "biome", biome::get));
        var result = new FunctionReturn();
        uniforms.update();
        uniforms.getVariable("blend").evaluateTo(uniforms, result);
        assertEquals(0f, result.floatReturn);
        for (Biome legacy : Biome.REGISTRY) {
            biome.set(ids.getBiomeId(legacy, false));
            uniforms.update();
            uniforms.getVariable("blend").evaluateTo(uniforms, result);
            assertEquals(legacy == Biomes.PLAINS ? 1f : 0f, result.floatReturn, legacy.getBiomeName());
        }
    }

    @Test
    void backportsUseExactRegistryPathsAndShareOneMacroAcrossNamespaces() {
        var registry = new RegistryNamespaced<ResourceLocation, Biome>();
        var other = register(registry, 52, "other:sulfur_caves", "Caverns");
        var first = register(registry, 17, "port:sulfur_caves", "Highlands");
        register(registry, 24, "port:ice_caves_edge", "Ice Caves");
        var macros = VanillaBiomeList.getDefines(registry);
        var running = compile(macros);
        assertEquals(registry.getIDForObject(first), Integer.parseInt(macros.get("BIOME_SULFUR_CAVES")));
        assertEquals(registry.getIDForObject(first), running.getBiomeId(registry, other, false));
        assertEquals(registry.getIDForObject(other), running.getBiomeId(registry, other, true));
        assertEquals("-1", macros.get("BIOME_ICE_CAVES"));

        var vanilla = register(registry, 64, "minecraft:sulfur_caves", "Underground");
        macros = VanillaBiomeList.getDefines(registry);
        var preview = compile(macros);
        assertEquals(registry.getIDForObject(vanilla), Integer.parseInt(macros.get("BIOME_SULFUR_CAVES")));
        assertEquals(registry.getIDForObject(vanilla), preview.getBiomeId(registry, first, false));
        assertEquals(registry.getIDForObject(vanilla), preview.getBiomeId(registry, other, false));
        assertEquals(registry.getIDForObject(first), running.getBiomeId(registry, other, false));
    }

    @Test
    void aProviderRetainingARemovedBiomeMatchesNeitherAbsentMacrosNorOtherBackports() {
        var registry = new RegistryNamespaced<ResourceLocation, Biome>();
        var active = register(registry, 48, "active:crimson_forest", "Crimson Forest");
        var removed = biome(new Biome.BiomeProperties("Crimson Forest"));
        removed.setRegistryName("removed", "crimson_forest");
        var macros = VanillaBiomeList.getDefines(registry);
        var ids = compile(macros);
        for (boolean legacy : new boolean[] {true, false}) {
            int id = ids.getBiomeId(registry, removed, legacy);
            assertNotEquals(Integer.parseInt(macros.get("BIOME_SULFUR_CAVES")), id);
            assertNotEquals(ids.getBiomeId(registry, active, legacy), id);
        }
    }

    @Test
    void rechecksTheIdsCompiledIntoAPackWhenForgeRestoresTheLocalRegistry() {
        var local = StandardMacros.getVanillaBiomeDefines();
        var original = compile(local);
        local.put("BIOME_CRIMSON_FOREST", Integer.toString(Biome.getIdForBiome(Biomes.PLAINS)));
        var remote = compile(local);
        assertFalse(remote.matchesRegistry());
        assertTrue(original.matchesRegistry());
    }

    private static Biome register(RegistryNamespaced<ResourceLocation, Biome> registry, int id, String key, String label) {
        var name = new ResourceLocation(key);
        var biome = biome(new Biome.BiomeProperties(label));
        biome.setRegistryName(name);
        registry.register(id, name, biome);
        return biome;
    }

    private static VanillaBiomeList compile(Map<String, String> macros) {
        return new VanillaBiomeList(macros.entrySet().stream().map(e -> new StringPair(e.getKey(), e.getValue())).toList());
    }

    @Test
    void mergesSnowMountainsForModernPacksAndKeepsTheRegistryIdForLegacyPacks() {
        var ids = compile(StandardMacros.getVanillaBiomeDefines());
        assertEquals(Biome.getIdForBiome(Biomes.ICE_MOUNTAINS), ids.getBiomeId(Biomes.ICE_MOUNTAINS, true));
        assertEquals(StandardMacros.getVanillaBiomeDefines().get("BIOME_SNOWY_PLAINS"),
            Integer.toString(ids.getBiomeId(Biomes.ICE_MOUNTAINS, false)));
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
