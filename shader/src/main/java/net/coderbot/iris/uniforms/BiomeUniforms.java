package net.coderbot.iris.uniforms;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;

import com.gtnewhorizons.angelica.compat.iris.BiomeCategoryCache;
import com.gtnewhorizons.angelica.compat.iris.ModdedBiomeDetector;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.parsing.BiomeCategories;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeBeach;
import net.minecraft.world.biome.BiomeDesert;
import net.minecraft.world.biome.BiomeEnd;
import net.minecraft.world.biome.BiomeForest;
import net.minecraft.world.biome.BiomeForestMutated;
import net.minecraft.world.biome.BiomeHell;
import net.minecraft.world.biome.BiomeHills;
import net.minecraft.world.biome.BiomeJungle;
import net.minecraft.world.biome.BiomeMesa;
import net.minecraft.world.biome.BiomeMushroomIsland;
import net.minecraft.world.biome.BiomeOcean;
import net.minecraft.world.biome.BiomePlains;
import net.minecraft.world.biome.BiomeRiver;
import net.minecraft.world.biome.BiomeSavanna;
import net.minecraft.world.biome.BiomeSavannaMutated;
import net.minecraft.world.biome.BiomeSnow;
import net.minecraft.world.biome.BiomeStoneBeach;
import net.minecraft.world.biome.BiomeSwamp;
import net.minecraft.world.biome.BiomeTaiga;
import net.minecraft.world.biome.BiomeVoid;
import net.minecraftforge.common.BiomeDictionary;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.ref.WeakReference;
import java.util.Locale;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_TICK;

public class BiomeUniforms {

    private static final Logger LOGGER = LogManager.getLogger("BiomeUniforms");
    private static final Minecraft client = Minecraft.getMinecraft();

    private static Biome cachedBiome = null;
    private static WeakReference<WorldClient> cachedWorld = new WeakReference<>(null);
    private static long cachedWorldTime = -1;
    private static BlockPos cachedPlayerPos = BlockPos.ORIGIN;

    public static void addBiomeUniforms(UniformHolder uniforms, VanillaBiomeList ids, boolean useLegacyIds) {
        uniforms.uniform1i(PER_TICK, "biome", () -> ids.getBiomeId(getCachedBiome(), useLegacyIds))
                .uniform1i(PER_TICK, "biome_category", BiomeUniforms::getBiomeCategory)
                .uniform1i(PER_TICK, "biome_precipitation", BiomeUniforms::getBiomePrecipitation)
                .uniform1f(PER_TICK, "rainfall", BiomeUniforms::getBiomeRainfall)
                .uniform1f(PER_TICK, "temperature", () -> (double) getBiomeTemperature());
    }

    private static Biome getCachedBiome() {
        final var player = client.player;
        final WorldClient world = client.world;
        if (player == null || world == null) {
            return null;
        }

        return getCachedBiome(world, MathHelper.floor(player.posX), MathHelper.floor(player.posY), MathHelper.floor(player.posZ));
    }

    static Biome getCachedBiome(WorldClient world, int playerX, int playerY, int playerZ) {
        final long worldTime = world.getTotalWorldTime();
        final boolean changedWorld = cachedWorld.get() != world;
        if (changedWorld || cachedBiome == null || cachedWorldTime != worldTime
            || cachedPlayerPos.getX() != playerX || cachedPlayerPos.getY() != playerY || cachedPlayerPos.getZ() != playerZ) {
            final BlockPos pos = new BlockPos(playerX, playerY, playerZ);
            cachedBiome = world.getBiome(pos);
            if (changedWorld) {
                cachedWorld = new WeakReference<>(world);
            }
            cachedWorldTime = worldTime;
            cachedPlayerPos = pos;
        }

        return cachedBiome;
    }

    static int getBiomePrecipitation(Biome biome, BlockPos pos) {
        if (biome == null) {
            return 0;
        }

        if (!biome.canRain() && !biome.isSnowyBiome()) {
            return 0;
        }

        final float temp = biome.getTemperature(pos);

        return temp >= 0.15F ? 1 : 2;
    }

    public static int getBiomePrecipitation() {
        final Biome biome = getCachedBiome();
        return getBiomePrecipitation(biome, cachedPlayerPos);
    }

    public static float getBiomeRainfall() {
        final Biome biome = getCachedBiome();
        return biome != null ? biome.getRainfall() : 0.0F;
    }

    static float getBiomeTemperature(Biome biome) {
        return biome != null ? biome.getDefaultTemperature() : 0.0F;
    }

    public static float getBiomeTemperature() {
        return getBiomeTemperature(getCachedBiome());
    }

    public static int getBiomeId() {
        Biome biome = getCachedBiome();
        return biome == null ? 0 : Biome.getIdForBiome(biome);
    }

    private static final Reference2ObjectMap<Class<? extends Biome>, BiomeCategories> VANILLA_CLASS_MAP = createVanillaClassMap();

    public static int getBiomeCategory() {
        return getBiomeCategory(getCachedBiome());
    }

    private static int determineBiomeCategory(Biome biome) {
        BiomeCategories category = null;

        if (isVanillaBiome(biome)) {
            category = getVanillaBiomeCategory(Biome.getIdForBiome(biome));

            if (category != null) {
                return category.ordinal();
            }

            if (BiomeDictionary.hasAnyType(biome)) {
                category = detectBiomeByBiomeDictionary(biome);
            }
        }

        if (category != null) {
            return category.ordinal();
        }

        category = detectVanillaBiomeByClass(biome);
        if (category != null) {
            return category.ordinal();
        }

        category = detectModdedBiome(biome);
        if (category != null) {
            return category.ordinal();
        }

        category = detectBiomeByName(biome);
        if (category != null) {
            return category.ordinal();
        }

        category = detectBiomeByProperties(biome);
        if (category != null) {
            return category.ordinal();
        }

        return BiomeCategories.NONE.ordinal();
    }

    private static BiomeCategories getVanillaBiomeCategory(int biomeID) {
        return switch (biomeID) {
            case 0, 10, 24 -> BiomeCategories.OCEAN;
            case 1 -> BiomeCategories.PLAINS;
            case 2, 17 -> BiomeCategories.DESERT;
            case 3, 20, 34 -> BiomeCategories.EXTREME_HILLS;
            case 4, 18, 27, 28, 29 -> BiomeCategories.FOREST;
            case 5, 19, 30, 31, 32, 33 -> BiomeCategories.TAIGA;
            case 6 -> BiomeCategories.SWAMP;
            case 7, 11 -> BiomeCategories.RIVER;
            case 8 -> BiomeCategories.NETHER;
            case 9 -> BiomeCategories.THE_END;
            case 12, 13 -> BiomeCategories.ICY;
            case 14, 15 -> BiomeCategories.MUSHROOM;
            case 16, 25, 26 -> BiomeCategories.BEACH;
            case 21, 22, 23 -> BiomeCategories.JUNGLE;
            case 35, 36 -> BiomeCategories.SAVANNA;
            case 37, 38, 39 -> BiomeCategories.MESA;
            default -> null;
        };
    }

    static int getBiomeCategory(Biome biome) {
        if (biome == null) {
            return BiomeCategories.NONE.ordinal();
        }

        if (biome instanceof BiomeCategoryCache cache) {
            final int cached = cache.iris$getCachedCategory();
            if (cached != -1) {
                return cached;
            }

            final int category = determineBiomeCategory(biome);
            cache.iris$setCachedCategory(category);
            final BiomeCategories[] categories = BiomeCategories.VALUES;
            final String categoryName = (category >= 0 && category < categories.length)
                ? categories[category].name()
                : "INVALID(" + category + ")";
            LOGGER.debug("Cached biome category for '{}': {}", biome.getBiomeName(), categoryName);

            return category;
        }

        return determineBiomeCategory(biome);
    }

    private static Reference2ObjectMap<Class<? extends Biome>, BiomeCategories> createVanillaClassMap() {
        final Reference2ObjectMap<Class<? extends Biome>, BiomeCategories> map = new Reference2ObjectOpenHashMap<>();
        map.put(BiomeStoneBeach.class, BiomeCategories.BEACH);
        map.put(BiomeBeach.class, BiomeCategories.BEACH);
        map.put(BiomeMushroomIsland.class, BiomeCategories.MUSHROOM);
        map.put(BiomeOcean.class, BiomeCategories.OCEAN);
        map.put(BiomePlains.class, BiomeCategories.PLAINS);
        map.put(BiomeDesert.class, BiomeCategories.DESERT);
        map.put(BiomeHills.class, BiomeCategories.EXTREME_HILLS);
        map.put(BiomeForest.class, BiomeCategories.FOREST);
        map.put(BiomeForestMutated.class, BiomeCategories.FOREST);
        map.put(BiomeTaiga.class, BiomeCategories.TAIGA);
        map.put(BiomeSwamp.class, BiomeCategories.SWAMP);
        map.put(BiomeRiver.class, BiomeCategories.RIVER);
        map.put(BiomeHell.class, BiomeCategories.NETHER);
        map.put(BiomeEnd.class, BiomeCategories.THE_END);
        map.put(BiomeSnow.class, BiomeCategories.ICY);
        map.put(BiomeJungle.class, BiomeCategories.JUNGLE);
        map.put(BiomeSavanna.class, BiomeCategories.SAVANNA);
        map.put(BiomeSavannaMutated.class, BiomeCategories.SAVANNA);
        map.put(BiomeMesa.class, BiomeCategories.MESA);
        map.put(BiomeVoid.class, BiomeCategories.NONE);
        return map;
    }

    private static BiomeCategories detectVanillaBiomeByClass(Biome biome) {
        final BiomeCategories direct = VANILLA_CLASS_MAP.get(biome.getClass());
        if (direct != null) {
            return direct;
        }

        for (var iterator = FastutilIterators.fastIterator(VANILLA_CLASS_MAP); iterator.hasNext(); ) {
            var entry = iterator.next();
            if (entry.getKey().isInstance(biome)) {
                return entry.getValue();
            }
        }

        return null;
    }

    private static BiomeCategories detectModdedBiome(Biome biome) {
        return ModdedBiomeDetector.detectModdedBiome(biome);
    }

    private static BiomeCategories detectBiomeByName(Biome biome) {
        final String biomeName = biome.getBiomeName();
        if (biomeName == null) return null;

        final String name = biomeName.toLowerCase(Locale.ROOT);

        if (name.contains("nether")) return BiomeCategories.NETHER;
        if (name.contains("end")) return BiomeCategories.THE_END;

        if (name.contains("ocean") || name.contains("sea")) return BiomeCategories.OCEAN;
        if (name.contains("river") || name.contains("stream")) return BiomeCategories.RIVER;
        if (name.contains("beach") || name.contains("shore") || name.contains("coast")) return BiomeCategories.BEACH;

        if (name.contains("mushroom")) return BiomeCategories.MUSHROOM;
        if (name.contains("swamp") || name.contains("marsh") || name.contains("bog")) return BiomeCategories.SWAMP;

        if (name.contains("jungle")) return BiomeCategories.JUNGLE;
        if (name.contains("savanna") || name.contains("savannah")) return BiomeCategories.SAVANNA;
        if (name.contains("mesa") || name.contains("badlands")) return BiomeCategories.MESA;
        if (name.contains("desert")) return BiomeCategories.DESERT;

        if (name.contains("mountain") || name.contains("peak") || name.contains("alpine") ||
            name.contains("cliff") || name.contains("crag")) return BiomeCategories.MOUNTAIN;

        if (name.contains("ice") || name.contains("frozen") || name.contains("snow") ||
            name.contains("arctic") || name.contains("tundra") || name.contains("glacier")) return BiomeCategories.ICY;

        if (name.contains("taiga") || name.contains("boreal") || name.contains("conifer")) return BiomeCategories.TAIGA;

        if (name.contains("forest") || name.contains("wood") || name.contains("grove") ||
            name.contains("thicket")) return BiomeCategories.FOREST;

        if (name.contains("plain") || name.contains("field") || name.contains("meadow") ||
            name.contains("grassland") || name.contains("prairie")) return BiomeCategories.PLAINS;

        return null;
    }

    private static BiomeCategories detectBiomeByProperties(Biome biome) {
        final float temp = biome.getDefaultTemperature();
        final float rain = biome.getRainfall();

        if (temp <= 0.0F && biome.isSnowyBiome()) {
            return BiomeCategories.ICY;
        }

        if (temp >= 2.0F && !biome.canRain()) {
            return BiomeCategories.DESERT;
        }

        if (temp >= 1.0F && rain <= 0.1F && !biome.canRain()) {
            return BiomeCategories.SAVANNA;
        }

        if (rain >= 0.85F && temp >= 0.5F && temp <= 1.0F) {
            return BiomeCategories.SWAMP;
        }

        if (temp >= 0.0F && temp <= 0.4F && rain >= 0.4F) {
            return BiomeCategories.TAIGA;
        }

        if (temp >= 0.4F && temp <= 0.9F && rain >= 0.5F) {
            return BiomeCategories.FOREST;
        }

        if (temp >= 0.4F && temp <= 1.0F && rain >= 0.3F && rain <= 0.6F) {
            return BiomeCategories.PLAINS;
        }

        return null;
    }

    private static BiomeCategories detectBiomeByBiomeDictionary(Biome biome) {
        if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.SAVANNA)) {
            return BiomeCategories.SAVANNA;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.JUNGLE)) {
            return BiomeCategories.JUNGLE;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.NETHER)) {
            return BiomeCategories.NETHER;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.END)) {
            return BiomeCategories.THE_END;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.MUSHROOM)) {
            return BiomeCategories.MUSHROOM;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.OCEAN)) {
            return BiomeCategories.OCEAN;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.RIVER)) {
            return BiomeCategories.RIVER;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.MESA)) {
            return BiomeCategories.MESA;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.FOREST)) {
            return BiomeCategories.FOREST;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.PLAINS)) {
            return BiomeCategories.PLAINS;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.MOUNTAIN)) {
            return BiomeCategories.MOUNTAIN;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.SWAMP)) {
            return BiomeCategories.SWAMP;
        } else if (BiomeDictionary.hasType(biome, BiomeDictionary.Type.SANDY)) {
            return BiomeCategories.DESERT;
        }

        return null;
    }

    private static boolean isVanillaBiome(Biome biome) {
        return biome.getRegistryName() != null
                && "minecraft".equals(biome.getRegistryName().getNamespace());
    }
}
