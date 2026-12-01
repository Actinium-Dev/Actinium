package com.dhj.actinium.resourcepack.entity;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class RandomTextureRulesTest {
    @BeforeAll
    static void initializeBiomes() { Bootstrap.register(); }

    @ParameterizedTest
    @CsvSource({"Nether,minecraft:hell,2", "IcePlains,minecraft:ice_flats,2", "IceFlats,minecraft:ice_flats,2",
        "minecraft:ice_flats,minecraft:ice_flats,2", "!IcePlains,minecraft:ice_flats,4", "!Nether,minecraft:plains,2",
        "'',minecraft:plains,4", "!,minecraft:plains,2", "unknown IcePlains,minecraft:ice_flats,2"})
    void spawnBiomeMatchesResolvedRegistryEntries(String filter, String biome, int expected) throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.1=2\nbiomes.1=" + filter + "\ntextures.2=4"),
                textures(), false, warnings::add);
        assertEquals(expected, rules.select(subject(0, biome, 64, null, 20, "clear")));
        assertEquals(filter.startsWith("unknown") ? 1 : 0, warnings.size());
    }

    @Test
    void legacyRulesUseSpawnBiomeAndHeightInNumericOrder() throws IOException {
        var rules = parseRules(props("""
            skins.10=4
            skins.2=2
            biomes.2=Forest
            minHeight.2=64
            maxHeight.2=90
            """), textures(), true, message -> fail(message));
        assertEquals(2, rules.select(subject(99, "minecraft:forest", 65, null, 20, "clear")));
        assertEquals(4, rules.select(subject(99, "minecraft:forest", 91, null, 20, "clear")));
        assertEquals(4, rules.select(subject(99, "minecraft:plains", 65, null, 20, "clear")));
    }

    @Test
    void sameIdentityChangesOnlyWhenLiveConditionsChange() throws IOException {
        var rules = parseRules(props("""
            textures.1=2 4
            weights.1=0 12
            name.1=ipattern:Ash*
            health.1=0-50%
            weather.1=rain thunder
            """), textures(), false, message -> fail(message));
        assertEquals(4, rules.select(subject(19, "minecraft:forest", 70, "ashwolf", 10, "rain")));
        assertEquals(1, rules.select(subject(19, "minecraft:forest", 70, "ashwolf", 10, "clear")));
        assertEquals(1, rules.select(subject(19, "minecraft:forest", 70, "ashwolf", 11, "rain")));
    }

    @Test
    void reportsInvalidRulesAndStillUsesLaterValidRules() throws IOException {
        var diagnostics = new ArrayList<String>();
        var rules = parseRules(props("textures.1=2-4\ntextures.3=4\n"), textures(), false, diagnostics::add);
        assertEquals(4, rules.select(subject(0, "minecraft:forest", 70, null, 20, "clear")));
        assertEquals(1, diagnostics.size());
        assertTrue(diagnostics.getFirst().contains("Missing texture"));
    }

    @Test
    void paddedRuleNumbersDoNotInterruptTextureSelection() throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.01=2\nskins.02=2\nskins.2=4"),
                textures(), false, warnings::add);
        assertEquals(4, rules.select(subject(0, "minecraft:forest", 70, null, 20, "clear")));
        assertEquals(2, warnings.size());
    }

    @Test
    void implicitVariantsUseOnlyAvailableIndices() {
        var rules = parseRules(null, textures(), false, message -> fail(message));
        assertEquals(1, rules.select(subject(0, "minecraft:forest", 64, null, 20, "clear")));
        assertEquals(4, rules.select(subject(2, "minecraft:forest", 64, null, 20, "clear")));
        assertEquals(4, rules.select(subject(2, "minecraft:plains", 70, "Wolf", 10, "rain")));
    }

    private static TreeSet<Integer> textures() { return new TreeSet<>(List.of(1, 2, 4)); }

    @ParameterizedTest
    @ValueSource(strings = {"optifine/random/entity", "mcpatcher/mob"})
    void zeroBeforeVariantNumberBelongsToBaseName(String folder, @TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path base = Files.createDirectories(assets.resolve("textures/entity"));
        Files.createFile(base.resolve("wolf.png"));
        Files.createFile(base.resolve("wolf0.png"));
        Path variants = Files.createDirectories(assets.resolve(folder));
        Files.createFile(variants.resolve("wolf02.png"));
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        var wolf = new ResourceLocation("textures/entity/wolf.png");
        var wolf0 = new ResourceLocation("textures/entity/wolf0.png");
        var seed = subject(1, "minecraft:plains", 64, null, 20, "clear");
        assertFalse(loaded.contains(wolf));
        assertEquals(new ResourceLocation(folder + "/wolf02.png"), loaded.select(wolf0, seed));

        Files.writeString(variants.resolve("wolf.properties"), "skins.1=2");
        loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(wolf, loaded.select(wolf, seed));
        Files.createFile(variants.resolve("wolf2.png"));
        loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(new ResourceLocation(folder + "/wolf2.png"), loaded.select(wolf, seed));
        assertEquals(new ResourceLocation(folder + "/wolf02.png"), loaded.select(wolf0, seed));
    }

    @Test
    void implicitModernDiscoveryExtendsOnlyForReachableVariants(@TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Files.createFile(Files.createDirectories(assets.resolve("textures/entity")).resolve("wolf.png"));
        Path variants = Files.createDirectories(assets.resolve("optifine/random/entity"));
        Files.createFile(variants.resolve("wolf12.png"));
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var base = new ResourceLocation("textures/entity/wolf.png");
        var twelve = new ResourceLocation("optifine/random/entity/wolf12.png");
        var seed = subject(2, "minecraft:plains", 64, null, 20, "clear");
        manager.reloadResources(packs);
        var loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, packs));
        assertFalse(loaded.contains(base));

        Files.createFile(Files.createDirectories(assets.resolve("mcpatcher/mob")).resolve("wolf2.png"));
        loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, packs));
        assertEquals(new ResourceLocation("mcpatcher/mob/wolf2.png"),
                loaded.select(base, subject(1, "minecraft:plains", 64, null, 20, "clear")));

        Path eleven = Files.createFile(variants.resolve("wolf11.png"));
        Files.createFile(variants.resolve("wolf14.png"));
        loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, packs));
        assertEquals(twelve, loaded.select(base, seed));
        assertEquals(base, loaded.select(base, subject(3, "minecraft:plains", 64, null, 20, "clear")));

        Files.delete(eleven);
        Files.writeString(variants.resolve("wolf.properties"), "textures.1=12");
        loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, packs));
        assertEquals(twelve, loaded.select(base, seed));
    }

    @Test
    void numberedTextureCanBeAVariantOfTwoExistingBaseNames(@TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path base = Files.createDirectories(assets.resolve("textures/entity"));
        Files.createFile(base.resolve("part.png"));
        Files.createFile(base.resolve("part1.png"));
        Path variants = Files.createDirectories(assets.resolve("optifine/random/entity"));
        Files.createFile(variants.resolve("part12.png"));
        Files.writeString(variants.resolve("part.properties"), "textures.1=12");
        Files.writeString(variants.resolve("part1.properties"), "textures.1=2");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        var entity = subject(0, "minecraft:plains", 64, null, 20, "clear");
        var shared = new ResourceLocation("optifine/random/entity/part12.png");
        assertEquals(shared, loaded.select(new ResourceLocation("textures/entity/part.png"), entity));
        assertEquals(shared, loaded.select(new ResourceLocation("textures/entity/part1.png"), entity));
    }

    private static RandomTextureRules parseRules(Properties properties, TreeSet<Integer> available, boolean legacy, Consumer<String> warn) {
        return RandomTextureRules.parse(properties, available, legacy, warn, new ResourceLocation("entity.properties"), "test pack");
    }

    @ParameterizedTest
    @MethodSource("textureIndexLists")
    void modernTextureListsRetainValidEntriesAndDuplicatePositions(String indices, int[] expected, int warningCount)
            throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.1=" + indices
                + "\nname.1=pattern:Ash*\ntextures.2=4"), textures(), false, warnings::add);
        for (int seed = 0; seed < expected.length * 2; seed++) {
            assertEquals(expected[seed % expected.length],
                    rules.select(subject(seed, "minecraft:plains", 64, "Ash Wolf", 20, "clear")));
            assertEquals(4, rules.select(subject(seed, "minecraft:plains", 64, "Stone", 20, "clear")));
        }
        assertEquals(warningCount, warnings.size());
    }

    private static Stream<Arguments> textureIndexLists() {
        return Stream.of(
                arguments("0", new int[]{1}, 0),
                arguments("0-0", new int[]{1}, 0),
                arguments("0 1 2", new int[]{1, 1, 2}, 0),
                arguments("0-2", new int[]{1, 1, 2}, 0),
                arguments("2 0 2 4", new int[]{2, 1, 2, 4}, 0),
                arguments("0,2,4", new int[]{1, 2, 4}, 0),
                arguments("2\t4", new int[]{2, 4}, 0),
                arguments("+0 +2 +4", new int[]{1, 2, 4}, 0),
                arguments("+0-+2", new int[]{1, 1, 2}, 0),
                arguments("1--2", new int[]{1, 2}, 0),
                arguments("-1-2", new int[]{1, 2}, 0),
                arguments("2 unknown 4", new int[]{2, 4}, 1),
                arguments("unknown 2", new int[]{2}, 1),
                arguments("4-2 2 4", new int[]{2, 4}, 1),
                arguments("2 -1 4", new int[]{2, 4}, 1),
                arguments("2 4-6-8 4", new int[]{2, 4}, 1),
                arguments("2 2147483648 4", new int[]{2, 4}, 1),
                arguments("2 4-2147483648", new int[]{2}, 1),
                arguments("unknown", new int[]{4}, 2),
                arguments("", new int[]{4}, 1),
                arguments(",,,", new int[]{4}, 1),
                arguments("4-2", new int[]{4}, 2),
                arguments("2 3 4", new int[]{4}, 1),
                arguments("2 0 2147483647", new int[]{4}, 1),
                arguments("0-2147483647", new int[]{4}, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"textures", "skins"})
    void directoryPacksApplyWeightsToEveryBaseTextureAlias(String property, @TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path vanilla = Files.createDirectories(assets.resolve("textures/entity"));
        Files.createFile(vanilla.resolve("wolf.png"));
        Path variants = Files.createDirectories(assets.resolve("optifine/random/entity"));
        Files.createFile(variants.resolve("wolf2.png"));
        Files.createFile(variants.resolve("wolf4.png"));
        Path config = variants.resolve("wolf.properties");
        Files.writeString(config, property + ".1=0-2\nweights.1=0 0 9\nname.1=pattern:Ash*\ntextures.2=4");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var index = ResourcePackTestSupport.index(manager, List.of(pack));
        var rules = RandomTexturePack.load(index);
        var base = new ResourceLocation("textures/entity/wolf.png");
        var matching = subject(5, "minecraft:plains", 64, "Ash Wolf", 20, "clear");
        assertEquals(new ResourceLocation("optifine/random/entity/wolf2.png"), rules.select(base, matching));
        assertEquals(new ResourceLocation("optifine/random/entity/wolf4.png"),
                rules.select(base, subject(5, "minecraft:plains", 64, "Stone", 20, "clear")));

        Files.writeString(config, property + ".1=unknown 0 2\nweights.1=3 0\ntextures.2=4");
        var updated = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(base, updated.select(base, matching));
        Files.delete(config);
        var implicit = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(new ResourceLocation("optifine/random/entity/wolf4.png"), implicit.select(base, matching));
        assertEquals(new ResourceLocation("optifine/random/entity/wolf2.png"), rules.select(base, matching));
    }

    @ParameterizedTest
    @CsvSource({
        "10,10.9,20.1,2", "50%,10.9,20.1,2", "54%,10.9,20.1,4",
        "60%,12.1,20.9,2", "0%,0,0,2", "0,0,0,2", "0%,-1,-1,4", "'',0,0,4"
    })
    void healthConditionsSelectByWholeHealthPoints(String condition, float current, float maximum, int expected) throws IOException {
        var rules = parseRules(props("textures.1=2\nhealth.1=" + condition + "\ntextures.2=4"), textures(),
                false, message -> fail(message));
        var subject = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, null, null, -1, -1, null, current, maximum,
                0, 0, "clear", -1, false, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(expected, rules.select(subject));
    }

    @Test
    void careerNamesAndNumbersSelectTheSameVillagerTexture() throws IOException {
        var named = parseRules(props("textures.1=2\nprofessions.1=farmer:fisherman,shepherd blacksmith:armor\n"),
            textures(), false, message -> fail(message));
        var numeric = parseRules(props("textures.1=2\nprofessions.1=0:2,3 3:1\n"), textures(), false, message -> fail(message));
        for (var rules : List.of(named, numeric)) {
            assertEquals(2, rules.select(villager("farmer", 2)));
            assertEquals(2, rules.select(villager("farmer", 3)));
            assertEquals(2, rules.select(villager("smith", 1)));
            assertEquals(1, rules.select(villager("farmer", 1)));
            assertEquals(1, rules.select(villager("librarian", 2)));
        }
    }

    @Test
    void numericProfessionIdsSupportForgeProfessionsAndCareerIds() throws IOException {
        var rules = parseRules(props("textures.1=2\nprofessions.1=6:+2 +7:1 8\ntextures.2=4"),
                textures(), false, message -> fail(message));
        assertTrue(rules.usesCareer());
        assertEquals(2, rules.select(villager(6, 2)));
        assertEquals(2, rules.select(villager(7, 1)));
        assertEquals(2, rules.select(villager(8, 0)));
        assertEquals(4, rules.select(villager(6, 1)));
        assertEquals(4, rules.select(villager(9, 0)));
    }

    @Test
    void unknownCareerSkipsQualifiedRuleButStillMatchesProfession() throws IOException {
        var rules = parseRules(props("""
            textures.1=2
            professions.1=farmer:fisherman
            textures.2=4
            professions.2=farmer
            """), textures(), false, message -> fail(message));
        assertEquals(4, rules.select(villager("farmer", 0)));
        assertEquals(2, rules.select(villager("farmer", 2)));
        assertEquals(1, rules.select(villager("librarian", 0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"farmer:0", "0:00", "minecraft:farmer:0", "test:merchant:0"})
    void zeroCareerSelectsOnlyUnassignedVillagers(String filter) throws IOException {
        var rules = parseRules(props("textures.1=2\nprofessions.1=" + filter + "\ntextures.2=4"),
                textures(), false, message -> fail(message));
        assertTrue(rules.usesCareer());
        String profession = filter.startsWith("test:") ? "test:merchant" : "minecraft:farmer";
        for (int career : List.of(0, 1)) {
            int professionId = profession.equals("test:merchant") ? -1 : 0;
            var subject = new RandomTextureRules.Subject(0, Biomes.PLAINS, 70, null, profession, professionId, career,
                    null, 20, 20, 0, 0, "clear", -1, false, RandomTextureRules.Kind.VILLAGER, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
            assertEquals(career == 0 ? 2 : 4, rules.select(subject));
        }
        assertEquals(4, rules.select(villager("librarian", 0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"farmer:unknown", "farmer:-1", "test:merchant:-1", "-1",
            "2147483648", "6:-1", "6:2147483648"})
    void invalidCareerKeepsLaterVillagerTextureRules(String filter) throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.1=2\nprofessions.1=" + filter + "\ntextures.2=4"),
                textures(), false, warnings::add);
        assertEquals(4, rules.select(villager("farmer", 0)));
        assertEquals(4, rules.select(villager("farmer", 1)));
        assertEquals(1, warnings.size());
    }

    @ParameterizedTest
    @MethodSource("packNameConditions")
    void namesSelectTexturesThroughThePackDirectory(boolean legacy, String filter, String name, int expected,
                                                    @TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path vanilla = Files.createDirectories(assets.resolve("textures/entity"));
        String prefix = legacy ? "mcpatcher/mob" : "optifine/random/entity";
        Path variants = Files.createDirectories(assets.resolve(prefix));
        Files.createFile(vanilla.resolve("wolf.png"));
        Files.createFile(variants.resolve("wolf2.png"));
        Files.createFile(variants.resolve("wolf4.png"));
        Files.writeString(variants.resolve("wolf.properties"), "textures.1=2\nname.1=" + filter + "\ntextures.2=4");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var rules = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(new ResourceLocation(prefix + "/wolf" + expected + ".png"), rules.select(
                new ResourceLocation("textures/entity/wolf.png"), subject(0, "minecraft:plains", 64, name, 20, "clear")));
    }

    private static Stream<Arguments> packNameConditions() {
        return Stream.of(
                arguments(false, "!pattern:Ash*", "Ash Wolf", 2),
                arguments(false, "!pattern:Ash*", "Stone", 4),
                arguments(false, "!pattern:Ash*", null, 4),
                arguments(false, "pattern:Ash*", "Ash\nWolf", 2),
                arguments(false, "ipattern:\\u0422\\u0415\\u0421\\u0422*", "тест\nволк", 2),
                arguments(false, "Ash\\\\nWolf", "Ash\nWolf", 2),
                arguments(false, "regex:Ash\\\\\\\\s+Wolf", "Ash Wolf", 2),
                arguments(false, "!Ash Wolf", "Ash Wolf", 2),
                arguments(false, "ipattern:ASH?", "Ashİ", 4),
                arguments(true, "!pattern:Ash*", "Ash Wolf", 4),
                arguments(true, "!pattern:Ash*", "Stone", 2),
                arguments(true, "!pattern:Ash*", null, 2));
    }

    @ParameterizedTest
    @MethodSource("rangeConditions")
    void rangePropertiesPreserveOtherConditions(String condition, int height, int health, long time, int moon,
                                                int expected, int warningCount) throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.1=2\nname.1=pattern:Ash*\n" + condition + "\ntextures.2=4"),
                textures(), false, warnings::add);
        var matching = new RandomTextureRules.Subject(0, Biomes.PLAINS, height, "Ash Wolf", null, -1, -1, null,
                health, 20, time, moon, "clear", -1, false, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        var other = new RandomTextureRules.Subject(0, Biomes.PLAINS, height, "Stone", null, -1, -1, null,
                health, 20, time, moon, "clear", -1, false, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(expected, rules.select(matching));
        assertEquals(4, rules.select(other));
        assertEquals(warningCount, warnings.size());
    }

    private static Stream<Arguments> rangeConditions() {
        return Stream.of(
                arguments("heights.1=", 64, 10, 12000, 3, 4, 0),
                arguments("heights.1=, ,", 64, 10, 12000, 3, 4, 0),
                arguments("heights.1=90-60", 64, 10, 12000, 3, 2, 0),
                arguments("heights.1=90-60", 91, 10, 12000, 3, 4, 0),
                arguments("heights.1=60,65-90", 64, 10, 12000, 3, 4, 0),
                arguments("heights.1=60,65-90", 65, 10, 12000, 3, 2, 0),
                arguments("heights.1=-10--1", -5, 10, 12000, 3, 2, 0),
                arguments("heights.1=-10--1", 0, 10, 12000, 3, 4, 0),
                arguments("heights.1=10-20 bad", 64, 10, 12000, 3, 2, 1),
                arguments("heights.1=2147483648", 64, 10, 12000, 3, 2, 1),
                arguments("heights.1=bad\nminHeight.1=70", 64, 10, 12000, 3, 4, 1),
                arguments("heights.1=bad\nminHeight.1=70", 75, 10, 12000, 3, 2, 1),
                arguments("heights.1=\nminHeight.1=70", 75, 10, 12000, 3, 4, 0),
                arguments("heights.1=80-60\nminHeight.1=100", 70, 10, 12000, 3, 2, 0),
                arguments("minHeight.1=0", 256, 10, 12000, 3, 2, 0),
                arguments("minHeight.1=0", 257, 10, 12000, 3, 4, 0),
                arguments("minHeight.1=90\nmaxHeight.1=60", 70, 10, 12000, 3, 2, 0),
                arguments("minHeight.1=90\nmaxHeight.1=60", 91, 10, 12000, 3, 4, 0),
                arguments("minHeight.1=-1", 64, 10, 12000, 3, 2, 1),
                arguments("maxHeight.1=bad", 64, 10, 12000, 3, 2, 1),
                arguments("maxHeight.1=65", -1, 10, 12000, 3, 4, 0),
                arguments("maxHeight.1=65", 0, 10, 12000, 3, 2, 0),
                arguments("health.1=60-40%", 64, 10, 12000, 3, 2, 0),
                arguments("health.1=bad", 64, 10, 12000, 3, 2, 1),
                arguments("moonPhase.1=", 64, 10, 12000, 3, 4, 0),
                arguments("moonPhase.1=6-2", 64, 10, 12000, 3, 2, 0),
                arguments("moonPhase.1=6-2", 64, 10, 12000, 7, 4, 0),
                arguments("moonPhase.1=0 bad", 64, 10, 12000, 3, 2, 1),
                arguments("dayTime.1=", 64, 10, 12000, 3, 4, 0),
                arguments("dayTime.1=14000-10000", 64, 10, 12000, 3, 2, 0),
                arguments("dayTime.1=14000-10000", 64, 10, 16000, 3, 4, 0),
                arguments("dayTime.1=bad", 64, 10, 12000, 3, 2, 1));
    }

    @ParameterizedTest
    @MethodSource("legacyRangeConditions")
    void legacyRangesKeepTheirExistingSelection(String condition, int height, int expected, int warningCount) throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("skins.1=2\n" + condition + "\nskins.2=4"),
                textures(), true, warnings::add);
        assertEquals(expected, rules.select(subject(0, "minecraft:plains", height, null, 20, "clear")));
        assertEquals(warningCount, warnings.size());
    }

    private static Stream<Arguments> legacyRangeConditions() {
        return Stream.of(
                arguments("heights.1=", 64, 2, 0),
                arguments("heights.1=90-60", 64, 4, 1),
                arguments("minHeight.1=0", 256, 4, 0),
                arguments("heights.1=\nminHeight.1=70", 64, 2, 0),
                arguments("health.1=", 64, 4, 0),
                arguments("health.1=%", 64, 4, 0));
    }

    @ParameterizedTest
    @MethodSource("weatherAndAgeConditions")
    void weatherAndAgeSelectTexturesThroughThePackDirectory(boolean legacy, String condition, String weather,
                                                            boolean baby, int expected, @TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path vanilla = Files.createDirectories(assets.resolve("textures/entity"));
        String prefix = legacy ? "mcpatcher/mob" : "optifine/random/entity";
        Path variants = Files.createDirectories(assets.resolve(prefix));
        Files.createFile(vanilla.resolve("wolf.png"));
        Files.createFile(variants.resolve("wolf2.png"));
        Files.createFile(variants.resolve("wolf4.png"));
        Files.writeString(variants.resolve("wolf.properties"), "textures.1=2\nname.1=Ash Wolf\n" + condition + "\ntextures.2=4");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var rules = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        var subject = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, "Ash Wolf", null, -1, -1, null,
                20, 20, 0, 0, weather, -1, baby, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(new ResourceLocation(prefix + "/wolf" + expected + ".png"), rules.select(
                new ResourceLocation("textures/entity/wolf.png"), subject));
        var unnamed = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, null, null, -1, -1, null,
                20, 20, 0, 0, weather, -1, baby, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(new ResourceLocation(prefix + "/wolf4.png"), rules.select(
                new ResourceLocation("textures/entity/wolf.png"), unnamed));
    }

    private static Stream<Arguments> weatherAndAgeConditions() {
        return Stream.of(
                arguments(false, "", "rain", false, 2),
                arguments(false, "weather.1=", "clear", false, 4),
                arguments(false, "weather.1=Rain THUNDER", "rain", false, 2),
                arguments(false, "weather.1=Rain THUNDER", "thunder", false, 2),
                arguments(false, "weather.1=Rain THUNDER", "clear", false, 4),
                arguments(false, "weather.1=rain rain", "rain", false, 2),
                arguments(false, "weather.1=snow", "clear", false, 2),
                arguments(false, "weather.1=rain snow", "clear", false, 2),
                arguments(false, "weather.1=rain,snow", "thunder", false, 2),
                arguments(false, "baby.1=TRUE  ", "clear", true, 2),
                arguments(false, "baby.1=TRUE  ", "clear", false, 4),
                arguments(false, "baby.1=FALSE", "clear", false, 2),
                arguments(false, "baby.1=FALSE", "clear", true, 4),
                arguments(false, "baby.1=", "clear", true, 2),
                arguments(false, "baby.1=yes", "clear", false, 2),
                arguments(false, "weather.1=rain\nbaby.1=yes", "rain", false, 2),
                arguments(false, "weather.1=rain\nbaby.1=yes", "clear", false, 4),
                arguments(false, "weather.1=snow\nbaby.1=true", "clear", true, 2),
                arguments(false, "weather.1=snow\nbaby.1=true", "clear", false, 4),
                arguments(true, "weather.1=", "clear", false, 2),
                arguments(true, "weather.1=rain snow", "clear", false, 4),
                arguments(true, "baby.1=TRUE", "clear", true, 4));
    }

    @ParameterizedTest
    @MethodSource("entitySpecificConditions")
    void entityConditionsApplyToTheCorrespondingKinds(boolean legacy, String condition, RandomTextureRules.Kind kind,
                                                     String color, boolean baby, int expected) throws IOException {
        var rules = parseRules(props("textures.1=2\nname.1=Ash Wolf\n" + condition + "\ntextures.2=4"),
                textures(), legacy, message -> fail(message));
        String profession = kind == RandomTextureRules.Kind.VILLAGER ? "minecraft:farmer" : null;
        int professionId = profession == null ? -1 : 0;
        var subject = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, "Ash Wolf", profession, professionId, 1, color,
                20, 20, 0, 0, "clear", -1, baby, kind, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(expected, rules.select(subject));
        var unnamed = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, null, profession, professionId, 1, color,
                20, 20, 0, 0, "clear", -1, baby, kind, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(4, rules.select(unnamed));
    }

    private static Stream<Arguments> entitySpecificConditions() {
        return Stream.of(
                arguments(false, "professions.1=farmer", RandomTextureRules.Kind.WOLF, null, false, 2),
                arguments(false, "professions.1=farmer", RandomTextureRules.Kind.LIVING, null, false, 2),
                arguments(false, "professions.1=farmer", RandomTextureRules.Kind.OTHER, null, false, 2),
                arguments(false, "professions.1=farmer", RandomTextureRules.Kind.VILLAGER, null, false, 2),
                arguments(false, "professions.1=librarian", RandomTextureRules.Kind.VILLAGER, null, false, 4),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.WOLF, "red", false, 2),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.WOLF, "blue", false, 4),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.WOLF, null, false, 4),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.LIVING, "blue", false, 2),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.LIVING, null, false, 2),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.OTHER, "blue", false, 2),
                arguments(false, "collarColors.1=red", RandomTextureRules.Kind.VILLAGER, null, false, 2),
                arguments(false, "collarColors.1=", RandomTextureRules.Kind.WOLF, "red", false, 4),
                arguments(false, "collarColors.1=", RandomTextureRules.Kind.LIVING, null, false, 2),
                arguments(false, "baby.1=true", RandomTextureRules.Kind.OTHER, null, false, 2),
                arguments(false, "baby.1=true", RandomTextureRules.Kind.LIVING, null, false, 4),
                arguments(false, "baby.1=true", RandomTextureRules.Kind.LIVING, null, true, 2),
                arguments(false, "baby.1=true", RandomTextureRules.Kind.VILLAGER, null, true, 2),
                arguments(false, "colors.1=red", RandomTextureRules.Kind.LIVING, "red", false, 2),
                arguments(false, "colors.1=red", RandomTextureRules.Kind.LIVING, "blue", false, 4),
                arguments(false, "colors.1=blue\ncollarColors.1=red", RandomTextureRules.Kind.WOLF, "red", false, 2),
                arguments(true, "professions.1=farmer", RandomTextureRules.Kind.WOLF, null, false, 4),
                arguments(true, "collarColors.1=red", RandomTextureRules.Kind.LIVING, "blue", false, 4),
                arguments(true, "baby.1=true", RandomTextureRules.Kind.OTHER, null, false, 4));
    }

    @ParameterizedTest
    @CsvSource({"red blue,red,2,0", "RED,red,2,0", "red unknown,red,4,1",
            "unknown red,red,4,1", "red,blue,4,0", "'',red,4,0", "silver,silver,2,0", "light_gray,silver,4,1"})
    void collarColorsValidateTheWholeRule(String condition, String color, int expected, int warningCount) throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.1=2\ncollarColors.1=" + condition + "\ntextures.2=4"),
                textures(), false, warnings::add);
        var subject = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, null, null, -1, -1, color,
                20, 20, 0, 0, "clear", -1, false, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(expected, rules.select(subject));
        assertEquals(warningCount, warnings.size());
    }

    @ParameterizedTest
    @MethodSource("dyeColors")
    void everyVanillaCollarColorSelectsItsTexture(EnumDyeColor color) throws IOException {
        var rules = parseRules(props("textures.1=2\ncollarColors.1=" + color.getName().toUpperCase(Locale.ROOT)
                        + "\ntextures.2=4"), textures(), false, message -> fail(message));
        var subject = new RandomTextureRules.Subject(0, Biomes.PLAINS, 64, null, null, -1, -1, color.getName(),
                20, 20, 0, 0, "clear", -1, false, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
        assertEquals(2, rules.select(subject));
    }

    private static Stream<EnumDyeColor> dyeColors() {
        return Stream.of(EnumDyeColor.values());
    }

    private static RandomTextureRules.Subject villager(String profession, int career) {
        return new RandomTextureRules.Subject(0, Biomes.PLAINS, 70, null, "minecraft:" + profession,
            switch (profession) {
                case "farmer" -> 0;
                case "librarian" -> 1;
                case "priest" -> 2;
                case "smith" -> 3;
                case "butcher" -> 4;
                case "nitwit" -> 5;
                default -> -1;
            }, career,
            null, 20, 20, 0, 0, "clear", -1, false, RandomTextureRules.Kind.VILLAGER, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
    }

    private static RandomTextureRules.Subject villager(int professionId, int career) {
        return new RandomTextureRules.Subject(0, Biomes.PLAINS, 70, null, "test:profession", professionId, career,
                null, 20, 20, 0, 0, "clear", -1, false, RandomTextureRules.Kind.VILLAGER, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
    }

    @Test
    void packDirectorySelectsTheWeightFormat(@TempDir Path directory) throws IOException {
        var assets = directory.resolve("assets/minecraft");
        var base = new ResourceLocation("textures/entity/test.png");
        Files.createDirectories(assets.resolve("textures/entity"));
        Files.createFile(assets.resolve(base.getPath()));
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        for (String prefix : List.of("mcpatcher/mob", "optifine/random/entity")) {
            boolean legacy = prefix.startsWith("mcpatcher");
            Path folder = Files.createDirectories(assets.resolve(prefix));
            for (int n = 2; n <= 4; n++) Files.createFile(folder.resolve("test" + n + ".png"));
            for (String weights : List.of("0 0 0", "3 3 3", "0 6", "0-2")) {
                Files.writeString(folder.resolve("test.properties"), "textures.1=2-4\nweights.1=" + weights);
                manager.reloadResources(List.of(pack));
                var rules = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
                int[] expected = switch (weights) {
                    case "0 0 0" -> legacy ? new int[]{2, 3, 4} : new int[]{2, 2, 2};
                    case "3 3 3" -> legacy ? new int[]{2, 3, 4} : new int[]{2, 2, 2};
                    case "0 6" -> legacy ? new int[]{4, 3, 3} : new int[]{4, 4, 4};
                    default -> legacy ? new int[]{2, 3, 4} : new int[]{3, 4, 4};
                };
                int firstSeed = weights.equals("0 6") ? 6 : 0;
                for (int i = 0; i < expected.length; i++) {
                    assertEquals(new ResourceLocation(prefix + "/test" + expected[i] + ".png"),
                            rules.select(base, subject(firstSeed + i, "minecraft:plains", 70, null, 20, "clear")),
                            prefix + " weights=" + weights);
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("modernWeights")
    void modernWeightsSkipInvalidEntriesAndFillMissingPositions(String weights, int seed, int expected, int warningCount)
            throws IOException {
        var warnings = new ArrayList<String>();
        var rules = parseRules(props("textures.1=1 2 4\nweights.1=" + weights
                + "\nname.1=Ash Wolf\ntextures.2=4"), textures(), false, warnings::add);
        assertEquals(expected, rules.select(subject(seed, "minecraft:plains", 64, "Ash Wolf", 20, "clear")));
        assertEquals(4, rules.select(subject(seed, "minecraft:plains", 64, "Stone", 20, "clear")));
        assertEquals(warningCount, warnings.size());
    }

    private static Stream<Arguments> modernWeights() {
        return Stream.of(
                arguments("+0 +6 +0", 0, 2, 0),
                arguments("+0 +6 +0", 5, 2, 0),
                arguments("unknown 0 6 0", 0, 2, 1),
                arguments("0 unknown 6 0", 0, 2, 1),
                arguments("0 2147483648 6 0", 0, 2, 1),
                arguments("0 6 invalid 0", 0, 2, 1),
                arguments("0 6 0 invalid", 0, 2, 1),
                arguments("0 6 0 2147483648", 0, 2, 1),
                arguments("0 4-2 6 0", 0, 2, 1),
                arguments("0 -1 6 0", 0, 2, 1),
                arguments("+0-+2", 0, 2, 0),
                arguments("+0-+2", 1, 4, 0),
                arguments("0--2", 0, 2, 0),
                arguments("0 0-2147483647", 0, 4, 0),
                arguments("2147483647 2147483647 0", Integer.MAX_VALUE, 2, 0),
                arguments("unknown", 0, 1, 2),
                arguments("2147483648", 0, 1, 2),
                arguments("", 0, 1, 1),
                arguments("0-0 0 0", 0, 1, 1),
                arguments("0 unknown 6", 6, 4, 1),
                arguments("0\t+6\t0", 0, 2, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"+0 +6 +0", "0 2147483648 6 0", "0 6 0 unknown"})
    void directoryPacksSelectUsingValidWeightEntries(String weights, @TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path vanilla = Files.createDirectories(assets.resolve("textures/entity"));
        Files.createFile(vanilla.resolve("wolf.png"));
        Path variants = Files.createDirectories(assets.resolve("optifine/random/entity"));
        Files.createFile(variants.resolve("wolf2.png"));
        Files.createFile(variants.resolve("wolf4.png"));
        Files.writeString(variants.resolve("wolf.properties"),
                "textures.1=1 2 4\nweights.1=" + weights + "\nname.1=Ash Wolf\ntextures.2=4");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var rules = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        var base = new ResourceLocation("textures/entity/wolf.png");
        assertEquals(new ResourceLocation("optifine/random/entity/wolf2.png"),
                rules.select(base, subject(0, "minecraft:plains", 64, "Ash Wolf", 20, "clear")));
        assertEquals(new ResourceLocation("optifine/random/entity/wolf4.png"),
                rules.select(base, subject(0, "minecraft:plains", 64, "Stone", 20, "clear")));
    }

    private static Properties props(String content) throws IOException {
        var result = new Properties();
        result.load(new StringReader(content));
        return result;
    }

    @ParameterizedTest
    @CsvSource({"optifine/random/entity,_armor,true", "mcpatcher/mob,_armor,false",
        "optifine/random/entity,_exploding,true", "mcpatcher/mob,_exploding,false",
        "optifine/random/entity,_overlay,false", "mcpatcher/mob,_overlay,true"})
    void layerSuffixDeterminesWhetherParentRulesApplyAcrossPacks(String prefix, String suffix, boolean inherits,
            @TempDir Path directory) throws IOException {
        Path lower = directory.resolve("lower"), upper = directory.resolve("upper");
        Path base = Files.createDirectories(lower.resolve("assets/test/textures/entity"));
        Files.createFile(base.resolve("mob" + suffix + ".png"));
        Path variants = Files.createDirectories(lower.resolve("assets/test").resolve(prefix));
        Files.createFile(variants.resolve("mob" + suffix + "2.png"));
        Path child = variants.resolve("mob" + suffix + ".properties");
        Files.writeString(child, "skins.1=1");
        Path parent = Files.createDirectories(upper.resolve("assets/test").resolve(prefix)).resolve("mob.properties");
        Files.writeString(parent, "skins.1=2");
        List<IResourcePack> packs = List.of(new FolderResourcePack(lower.toFile()), new FolderResourcePack(upper.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        var layer = new ResourceLocation("test", "textures/entity/mob" + suffix + ".png");
        var alternate = new ResourceLocation("test", prefix + "/mob" + suffix + "2.png");
        var seed = subject(0, "minecraft:plains", 64, null, 20, "clear");
        var loaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, packs));
        assertEquals(layer, loaded.select(layer, seed));
        Files.delete(child);
        manager.reloadResources(packs);
        var reloaded = RandomTexturePack.load(ResourcePackTestSupport.index(manager, packs));
        assertEquals(inherits ? alternate : layer, reloaded.select(layer, seed));
        assertEquals(alternate, reloaded.select(layer, subject(1, "minecraft:plains", 64, null, 20, "clear")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mcpatcher/mob", "optifine/random/entity"})
    void dependentTexturesResolveParentRulesAgainstTheirOwnVariants(String prefix, @TempDir Path directory) throws IOException {
        Path assets = directory.resolve("assets/minecraft");
        Path vanilla = Files.createDirectories(assets.resolve("textures/entity/wolf"));
        Files.createFile(vanilla.resolve("wolf.png"));
        Files.createFile(vanilla.resolve("wolf_eyes.png"));
        Path variants = Files.createDirectories(assets.resolve(prefix).resolve("wolf"));
        Files.createFile(variants.resolve("wolf3.png"));
        Files.createFile(variants.resolve("wolf_eyes2.png"));
        Path parent = variants.resolve("wolf.properties");
        Path child = variants.resolve("wolf_eyes.properties");
        Files.writeString(parent, "textures.1=2\ntextures.2=3");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var base = new ResourceLocation("textures/entity/wolf/wolf.png");
        var eyes = new ResourceLocation("textures/entity/wolf/wolf_eyes.png");
        var numberedEyes = new ResourceLocation(prefix + "/wolf/wolf_eyes2.png");
        var subject = subject(0, "minecraft:plains", 70, null, 20, "clear");
        var inherited = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(new ResourceLocation(prefix + "/wolf/wolf3.png"), inherited.select(base, subject));
        assertEquals(numberedEyes, inherited.select(eyes, subject));

        Files.writeString(child, "textures.1=1");
        var overridden = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(eyes, overridden.select(eyes, subject));
        Files.delete(child);
        Files.delete(parent);
        var implicit = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(pack)));
        assertEquals(numberedEyes, implicit.select(eyes, subject(1, "minecraft:plains", 70, null, 20, "clear")));
        assertEquals(numberedEyes, inherited.select(eyes, subject));
    }

    private static RandomTextureRules.Subject subject(int seed, String biome, int y, String name, float health, String weather) {
        return new RandomTextureRules.Subject(seed, Biome.REGISTRY.getObject(new ResourceLocation(biome)), y, name, null, -1, -1, null,
                health, 20, 0, 0, weather, -1, false, RandomTextureRules.Kind.WOLF, () -> fail("Unexpected block lookup"), () -> fail("Unexpected NBT lookup"));
    }
}
