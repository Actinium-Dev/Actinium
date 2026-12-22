package net.coderbot.iris.uniforms;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import net.minecraft.init.Biomes;
import net.minecraft.world.biome.Biome;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VanillaBiomeList {
    public enum MacroUsage {
        SHARED, LEGACY_VARIANT, MODERN
    }

    private static final String BIOME_MACRO_PREFIX = "BIOME_";
    private static final String QUOTED_STRING = "\"(?:[^\"\\\\]|\\\\.)*\"";
    private static final Pattern COMMENT_OR_STRING = Pattern.compile("//.*|/\\*.*?(?:\\*/|$)|" + QUOTED_STRING);
    private static final Pattern SOURCE_TOKEN = Pattern.compile(
        QUOTED_STRING
            + "|^\\s*#\\s*(?:ifdef|ifndef|define|undef)\\s+BIOME_\\w+"
            + "|\\bdefined(?:\\s*\\(\\s*|\\s+)BIOME_\\w+"
            + "|\\bBIOME_\\w+\\b");

    private static final List<String> ABSENT_BIOMES = List.of(
        "SOUL_SAND_VALLEY", "CRIMSON_FOREST", "WARPED_FOREST", "BASALT_DELTAS",
        "LUSH_CAVES", "PALE_GARDEN", "MANGROVE_SWAMP", "BAMBOO_JUNGLE", "MEADOW", "CHERRY_GROVE",
        "GROVE", "SNOWY_SLOPES", "FROZEN_PEAKS", "JAGGED_PEAKS", "STONY_PEAKS", "WARM_OCEAN",
        "LUKEWARM_OCEAN", "DEEP_LUKEWARM_OCEAN", "COLD_OCEAN", "DEEP_COLD_OCEAN", "DEEP_FROZEN_OCEAN",
        "DRIPSTONE_CAVES", "DEEP_DARK");

    private static final Map<String, Biome> BIOMES_BY_NAME = new LinkedHashMap<>();
    private static final Map<Biome, Biome> MERGED_BIOMES = new Reference2ReferenceOpenHashMap<>();
    private static final Set<String> MODERN_ONLY_NAMES = new HashSet<>(ABSENT_BIOMES);

    static {
        biome(Biomes.OCEAN, "OCEAN", "OCEAN");
        biome(Biomes.PLAINS, "PLAINS", "PLAINS");
        biome(Biomes.DESERT, "DESERT", "DESERT");
        biome(Biomes.EXTREME_HILLS, "EXTREME_HILLS", "WINDSWEPT_HILLS");
        biome(Biomes.FOREST, "FOREST", "FOREST");
        biome(Biomes.TAIGA, "TAIGA", "TAIGA");
        biome(Biomes.SWAMPLAND, "SWAMPLAND", "SWAMP");
        biome(Biomes.RIVER, "RIVER", "RIVER");
        biome(Biomes.HELL, "HELL", "NETHER_WASTES");
        biome(Biomes.SKY, "SKY", "THE_END");
        biome(Biomes.FROZEN_OCEAN, "FROZEN_OCEAN", "FROZEN_OCEAN");
        biome(Biomes.FROZEN_RIVER, "FROZEN_RIVER", "FROZEN_RIVER");
        biome(Biomes.ICE_PLAINS, "ICE_PLAINS", "SNOWY_PLAINS");
        biome(Biomes.ICE_MOUNTAINS, "ICE_MOUNTAINS", "SNOWY_PLAINS");
        biome(Biomes.MUSHROOM_ISLAND, "MUSHROOM_ISLAND", "MUSHROOM_FIELDS");
        biome(Biomes.MUSHROOM_ISLAND_SHORE, "MUSHROOM_ISLAND_SHORE", "MUSHROOM_FIELDS");
        biome(Biomes.BEACH, "BEACH", "BEACH");
        biome(Biomes.DESERT_HILLS, "DESERT_HILLS", "DESERT");
        biome(Biomes.FOREST_HILLS, "FOREST_HILLS", "FOREST");
        biome(Biomes.TAIGA_HILLS, "TAIGA_HILLS", "TAIGA");
        biome(Biomes.EXTREME_HILLS_EDGE, "EXTREME_HILLS_EDGE", "WINDSWEPT_HILLS");
        biome(Biomes.JUNGLE, "JUNGLE", "JUNGLE");
        biome(Biomes.JUNGLE_HILLS, "JUNGLE_HILLS", "JUNGLE");
        biome(Biomes.JUNGLE_EDGE, "JUNGLE_EDGE", "SPARSE_JUNGLE");
        biome(Biomes.DEEP_OCEAN, "DEEP_OCEAN", "DEEP_OCEAN");
        biome(Biomes.STONE_BEACH, "STONE_BEACH", "STONY_SHORE");
        biome(Biomes.COLD_BEACH, "COLD_BEACH", "SNOWY_BEACH");
        biome(Biomes.BIRCH_FOREST, "BIRCH_FOREST", "BIRCH_FOREST");
        biome(Biomes.BIRCH_FOREST_HILLS, "BIRCH_FOREST_HILLS", "BIRCH_FOREST");
        biome(Biomes.ROOFED_FOREST, "ROOFED_FOREST", "DARK_FOREST");
        biome(Biomes.COLD_TAIGA, "COLD_TAIGA", "SNOWY_TAIGA");
        biome(Biomes.COLD_TAIGA_HILLS, "COLD_TAIGA_HILLS", "SNOWY_TAIGA");
        biome(Biomes.REDWOOD_TAIGA, "REDWOOD_TAIGA", "OLD_GROWTH_PINE_TAIGA");
        biome(Biomes.REDWOOD_TAIGA_HILLS, "REDWOOD_TAIGA_HILLS", "OLD_GROWTH_PINE_TAIGA");
        biome(Biomes.EXTREME_HILLS_WITH_TREES, "EXTREME_HILLS_WITH_TREES", "WINDSWEPT_FOREST");
        biome(Biomes.SAVANNA, "SAVANNA", "SAVANNA");
        biome(Biomes.SAVANNA_PLATEAU, "SAVANNA_PLATEAU", "SAVANNA_PLATEAU");
        biome(Biomes.MESA, "MESA", "BADLANDS");
        biome(Biomes.MESA_ROCK, "MESA_ROCK", "WOODED_BADLANDS");
        biome(Biomes.MESA_CLEAR_ROCK, "MESA_CLEAR_ROCK", "BADLANDS");
        biome(Biomes.VOID, "VOID", "THE_VOID");

        biome(Biomes.MUTATED_PLAINS, "MUTATED_PLAINS", "SUNFLOWER_PLAINS");
        biome(Biomes.MUTATED_DESERT, "MUTATED_DESERT", "DESERT");
        biome(Biomes.MUTATED_EXTREME_HILLS, "MUTATED_EXTREME_HILLS", "WINDSWEPT_GRAVELLY_HILLS");
        biome(Biomes.MUTATED_FOREST, "MUTATED_FOREST", "FLOWER_FOREST");
        biome(Biomes.MUTATED_TAIGA, "MUTATED_TAIGA", "TAIGA");
        biome(Biomes.MUTATED_SWAMPLAND, "MUTATED_SWAMPLAND", "SWAMP");
        biome(Biomes.MUTATED_ICE_FLATS, "MUTATED_ICE_FLATS", "ICE_SPIKES");
        biome(Biomes.MUTATED_JUNGLE, "MUTATED_JUNGLE", "JUNGLE");
        biome(Biomes.MUTATED_JUNGLE_EDGE, "MUTATED_JUNGLE_EDGE", "SPARSE_JUNGLE");
        biome(Biomes.MUTATED_BIRCH_FOREST, "MUTATED_BIRCH_FOREST", "OLD_GROWTH_BIRCH_FOREST");
        biome(Biomes.MUTATED_BIRCH_FOREST_HILLS, "MUTATED_BIRCH_FOREST_HILLS", "OLD_GROWTH_BIRCH_FOREST");
        biome(Biomes.MUTATED_ROOFED_FOREST, "MUTATED_ROOFED_FOREST", "DARK_FOREST");
        biome(Biomes.MUTATED_TAIGA_COLD, "MUTATED_TAIGA_COLD", "SNOWY_TAIGA");
        biome(Biomes.MUTATED_REDWOOD_TAIGA, "MUTATED_REDWOOD_TAIGA", "OLD_GROWTH_SPRUCE_TAIGA");
        biome(Biomes.MUTATED_REDWOOD_TAIGA_HILLS, "MUTATED_REDWOOD_TAIGA_HILLS", "OLD_GROWTH_SPRUCE_TAIGA");
        biome(Biomes.MUTATED_EXTREME_HILLS_WITH_TREES, "MUTATED_EXTREME_HILLS_WITH_TREES", "WINDSWEPT_GRAVELLY_HILLS");
        biome(Biomes.MUTATED_SAVANNA, "MUTATED_SAVANNA", "WINDSWEPT_SAVANNA");
        biome(Biomes.MUTATED_SAVANNA_ROCK, "MUTATED_SAVANNA_ROCK", "WINDSWEPT_SAVANNA");
        biome(Biomes.MUTATED_MESA, "MUTATED_MESA", "ERODED_BADLANDS");
        biome(Biomes.MUTATED_MESA_ROCK, "MUTATED_MESA_ROCK", "WOODED_BADLANDS");
        biome(Biomes.MUTATED_MESA_CLEAR_ROCK, "MUTATED_MESA_CLEAR_ROCK", "BADLANDS");

        for (String name : List.of("SMALL_END_ISLANDS", "END_MIDLANDS", "END_HIGHLANDS", "END_BARRENS")) {
            BIOMES_BY_NAME.put(name, Biomes.SKY);
            MODERN_ONLY_NAMES.add(name);
        }
        BIOMES_BY_NAME.put("SWAMP_HILLS", Biomes.SWAMPLAND);
        BIOMES_BY_NAME.put("MEGA_TAIGA", Biomes.REDWOOD_TAIGA);
        BIOMES_BY_NAME.put("MEGA_TAIGA_HILLS", Biomes.REDWOOD_TAIGA_HILLS);
        BIOMES_BY_NAME.put("EXTREME_HILLS_PLUS", Biomes.EXTREME_HILLS_WITH_TREES);
        BIOMES_BY_NAME.put("MESA_PLATEAU_F", Biomes.MESA_ROCK);
        BIOMES_BY_NAME.put("MESA_PLATEAU", Biomes.MESA_CLEAR_ROCK);
    }

    private VanillaBiomeList() {}

    private static void biome(Biome biome, String legacyName, String modernName) {
        BIOMES_BY_NAME.put(legacyName, biome);
        Biome canonical = BIOMES_BY_NAME.putIfAbsent(modernName, biome);
        if (canonical == null) {
            MODERN_ONLY_NAMES.add(modernName);
        } else if (canonical != biome) {
            MERGED_BIOMES.put(biome, canonical);
        }
    }

    public static MacroUsage scanMacroUsage(Iterable<String> lines) {
        MacroUsage usage = MacroUsage.SHARED;
        boolean inBlockComment = false;
        Matcher comments = COMMENT_OR_STRING.matcher("");
        Matcher tokens = SOURCE_TOKEN.matcher("");
        for (String line : lines) {
            if (inBlockComment) {
                int end = line.indexOf("*/");
                if (end < 0) {
                    continue;
                }
                line = line.substring(end + 2);
                inBlockComment = false;
            }
            if (line.indexOf("/*") >= 0 || (line.contains(BIOME_MACRO_PREFIX) && line.indexOf("//") >= 0)) {
                StringBuilder uncommented = new StringBuilder(line.length());
                int start = 0;
                comments.reset(line);
                while (comments.find()) {
                    if (line.charAt(comments.start()) != '/') {
                        continue;
                    }
                    uncommented.append(line, start, comments.start()).append(' ');
                    int end = comments.end();
                    if (line.charAt(comments.start() + 1) == '*') {
                        inBlockComment = end - comments.start() < 4 || !line.startsWith("*/", end - 2);
                    }
                    start = end;
                }
                line = uncommented.append(line, start, line.length()).toString();
            }
            if (!line.contains(BIOME_MACRO_PREFIX)) {
                continue;
            }
            tokens.reset(line);
            while (tokens.find()) {
                String token = tokens.group();
                if (token.startsWith(BIOME_MACRO_PREFIX)) {
                    String name = token.substring(BIOME_MACRO_PREFIX.length());
                    if (MODERN_ONLY_NAMES.contains(name)) {
                        return MacroUsage.MODERN;
                    }
                    if (MERGED_BIOMES.containsKey(BIOMES_BY_NAME.get(name))) {
                        usage = MacroUsage.LEGACY_VARIANT;
                    }
                }
            }
        }
        return usage;
    }

    public static Map<String, String> getDefines() {
        Map<String, String> defines = new LinkedHashMap<>();
        BIOMES_BY_NAME.forEach((name, biome) -> defines.put(BIOME_MACRO_PREFIX + name, Integer.toString(Biome.getIdForBiome(biome))));
        // Keep the previous sentinels after -1000 was retired for Nether Wastes.
        for (int index = 0; index < ABSENT_BIOMES.size(); index++) {
            defines.put(BIOME_MACRO_PREFIX + ABSENT_BIOMES.get(index), Integer.toString(-1001 - index));
        }
        return defines;
    }

    static Biome getMergedBiome(Biome biome) {
        return MERGED_BIOMES.getOrDefault(biome, biome);
    }
}
