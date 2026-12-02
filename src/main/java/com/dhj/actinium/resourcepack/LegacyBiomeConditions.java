package com.dhj.actinium.resourcepack;

import net.minecraft.init.Biomes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Resolves resource-pack biome names once per rule at reload time. */
public final class LegacyBiomeConditions {
    private LegacyBiomeConditions() {}

    public static Predicate<Biome> parse(String value, Consumer<String> warn) {
        if (value == null) return null;
        String names = value.trim();
        boolean inverted = names.startsWith("!");
        if (inverted) names = names.substring(1).trim();
        Set<Biome> selected = new HashSet<>();
        if (!names.isEmpty()) {
            for (String name : names.split("\\s+")) {
                Biome biome = resolve(name);
                if (biome == null) warn.accept("Unknown biome: " + name);
                else selected.add(biome);
            }
        }
        return biome -> biome != null && selected.contains(biome) != inverted;
    }

    private static Biome resolve(String name) {
        if (name.equalsIgnoreCase("nether")) return Biomes.HELL;
        var id = new ResourceLocation(name.toLowerCase(Locale.ROOT));
        Biome exact = Biome.REGISTRY.getObject(id);
        if (exact != null) return exact;
        String compact = id.getPath().replace("_", "");
        boolean unqualified = name.indexOf(':') < 0;
        for (ResourceLocation key : Biome.REGISTRY.getKeys()) {
            Biome biome = Biome.REGISTRY.getObject(key);
            boolean sameDomain = key.getNamespace().equals(id.getNamespace());
            if (sameDomain && key.getPath().replace("_", "").equals(compact)) return biome;
            if ((unqualified || sameDomain) && biome.getBiomeName().replace(" ", "").equalsIgnoreCase(compact)) return biome;
        }
        return null;
    }
}
