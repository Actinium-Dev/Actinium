package com.dhj.actinium.resourcepack.gui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

import net.minecraft.item.EnumDyeColor;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import org.apache.commons.lang3.StringEscapeUtils;

/** Matches one OptiFine container rule before selecting a texture from its mapping. */
record ContainerRule(ContainerGui container, Map<ResourceLocation, ResourceLocation> textures, Predicate<String> name,
                     Predicate<String> biome, Predicate<Integer> height, Map<String, Boolean> chest,
                     Predicate<Integer> levels, List<Profession> professions, @Nullable Set<String> variants,
                     @Nullable Set<EnumDyeColor> colors) {
    private static final Pattern RANGE = Pattern.compile("(-?\\d+)(?:-(-?\\d+))?");
    private static final List<String> PROFESSIONS = List.of("farmer", "librarian", "priest", "smith", "butcher", "nitwit");
    private static final List<List<String>> CAREERS = List.of(
            List.of("farmer", "fisherman", "shepherd", "fletcher"), List.of("librarian", "cartographer"), List.of("cleric"),
            List.of("armor", "weapon", "tool"), List.of("butcher", "leather"), List.of("nitwit"));

    static ContainerRule parse(ResourceLocation file, Properties properties) {
        ContainerGui container = ContainerGui.valueOf(properties.getProperty("container", "").trim().toUpperCase(Locale.ROOT));
        Map<ResourceLocation, ResourceLocation> textures = new HashMap<>();
        String texture = properties.getProperty("texture");
        if (texture != null && container.texture() != null) {
            textures.put(container.texture(), texture(file, texture));
        }
        for (String key : properties.stringPropertyNames()) {
            if (key.startsWith("texture.")) {
                String source = key.substring("texture.".length()).replace('\\', '/');
                if (source.startsWith("/")) source = source.substring(1);
                if (!source.endsWith(".png")) source += ".png";
                textures.put(new ResourceLocation("textures/gui/" + source), texture(file, properties.getProperty(key)));
            }
        }
        if (textures.isEmpty()) throw new IllegalArgumentException("Container rule has no texture mappings");
        Map<String, Boolean> chest = new HashMap<>();
        for (String key : List.of("large", "trapped", "christmas", "ender")) {
            String value = properties.getProperty(key);
            if (value == null) continue;
            value = value.trim();
            if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                throw new IllegalArgumentException("Invalid " + key + ": " + value);
            }
            chest.put(key, Boolean.parseBoolean(value));
        }
        Set<String> variants = properties.containsKey("variants") ? words(properties.getProperty("variants")) : null;
        Set<String> allowed = switch (container) {
            case HORSE -> Set.of("horse", "donkey", "mule", "llama");
            case DISPENSER -> Set.of("dispenser", "dropper");
            default -> Set.of();
        };
        if (variants != null && !allowed.containsAll(variants)) throw new IllegalArgumentException("Invalid container variants");
        Set<EnumDyeColor> colors = null;
        if (properties.containsKey("colors")) {
            var parsed = new HashSet<EnumDyeColor>();
            for (String color : words(properties.getProperty("colors"))) {
                parsed.add(Arrays.stream(EnumDyeColor.values()).filter(dye -> dye.getName().equals(color)
                        || dye.getTranslationKey().equalsIgnoreCase(color)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Invalid container color: " + color)));
            }
            colors = Set.copyOf(parsed);
        }
        String biome = properties.getProperty("biomes");
        boolean inverted = biome != null && biome.startsWith("!");
        Set<String> biomes = biome == null ? Set.of() : words(inverted ? biome.substring(1) : biome).stream()
                .map(ContainerRule::biomeName).collect(Collectors.toUnmodifiableSet());
        return new ContainerRule(container, Map.copyOf(textures), name(properties.getProperty("name")),
                biome == null ? ignored -> true : value -> value != null && biomes.contains(value) != inverted,
                ranges(properties.getProperty("heights")), Map.copyOf(chest), ranges(properties.getProperty("levels")),
                professions(properties.getProperty("professions", "")), variants, colors);
    }

    boolean matches(ContainerSubject subject) {
        if (subject.container() != container || !biome.test(subject.biome() == null ? null : subject.biome().toString())
                || !height.test(subject.height()) || !name.test(subject.name())) return false;
        return switch (container) {
            case CHEST -> subject.details() instanceof ContainerSubject.Chest value
                    && flag("large", value.large()) && flag("trapped", value.trapped())
                    && flag("christmas", value.christmas()) && flag("ender", value.ender());
            case BEACON -> subject.details() instanceof ContainerSubject.Beacon value && levels.test(value.levels());
            case DISPENSER -> subject.details() instanceof ContainerSubject.Dispenser value
                    && (variants == null || variants.contains(value.variant()));
            case SHULKER_BOX -> subject.details() instanceof ContainerSubject.Shulker value
                    && (colors == null || colors.contains(value.color()));
            case HORSE -> subject.details() instanceof ContainerSubject.Horse value
                    && (variants == null || value.variant() != null && variants.contains(value.variant()))
                    && (colors == null || !"llama".equals(value.variant()) || value.color() != null && colors.contains(value.color()));
            case VILLAGER -> subject.details() instanceof ContainerSubject.Villager value
                    && (professions.isEmpty() || professions.stream().anyMatch(profession -> profession.matches(value)));
            default -> true;
        };
    }

    boolean usesCareer() {
        return professions.stream().anyMatch(profession -> !profession.careers.isEmpty());
    }

    private boolean flag(String key, boolean value) {
        return !chest.containsKey(key) || chest.get(key) == value;
    }

    private static ResourceLocation texture(ResourceLocation rule, String value) {
        value = value.trim().replace('\\', '/');
        if (value.isEmpty()) throw new IllegalArgumentException("Empty container texture");
        boolean namespaced = value.contains(":");
        ResourceLocation parsed = new ResourceLocation(value);
        String path = parsed.getPath();
        if (path.startsWith("assets/minecraft/")) path = path.substring("assets/minecraft/".length());
        else if (path.startsWith("~/")) path = "optifine/" + path.substring(2);
        else if (path.startsWith("/")) path = "optifine/" + path.substring(1);
        else if (!namespaced && !path.startsWith("textures/") && !path.startsWith("optifine/") && !path.startsWith("mcpatcher/")) {
            path = rule.getPath().substring(0, rule.getPath().lastIndexOf('/') + 1) + path;
        }
        List<String> segments = new ArrayList<>();
        for (String segment : path.split("/")) {
            if (segment.equals("..")) {
                if (segments.isEmpty()) throw new IllegalArgumentException("Container texture escapes its namespace");
                segments.removeLast();
            } else if (!segment.equals(".") && !segment.isEmpty()) {
                segments.add(segment);
            }
        }
        path = String.join("/", segments);
        return new ResourceLocation(namespaced ? parsed.getNamespace() : rule.getNamespace(), path.endsWith(".png") ? path : path + ".png");
    }

    private static Predicate<String> name(@Nullable String value) {
        if (value == null) return ignored -> true;
        boolean negated = value.startsWith("!");
        String text = negated ? value.substring(1) : value;
        int colon = text.indexOf(':');
        String mode = colon < 0 ? "" : text.substring(0, colon);
        String expression = StringEscapeUtils.unescapeJava(colon < 0 ? text : text.substring(colon + 1));
        int flags = mode.equals("ipattern") || mode.equals("iregex") ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        String regex = switch (mode) {
            case "regex", "iregex" -> expression;
            case "pattern", "ipattern" -> {
                StringBuilder glob = new StringBuilder();
                for (int i = 0; i < expression.length(); i++) {
                    char character = expression.charAt(i);
                    glob.append(character == '*' ? ".*" : character == '?' ? "." : Pattern.quote(String.valueOf(character)));
                }
                yield glob.toString();
            }
            default -> Pattern.quote(StringEscapeUtils.unescapeJava(text));
        };
        Pattern pattern = Pattern.compile(regex, flags);
        return name -> (name != null && pattern.matcher(name).matches()) != negated;
    }

    private static Predicate<Integer> ranges(@Nullable String value) {
        if (value == null) return ignored -> true;
        List<int[]> ranges = new ArrayList<>();
        for (String token : words(value)) {
            var matcher = RANGE.matcher(token);
            if (!matcher.matches()) throw new IllegalArgumentException("Invalid container range: " + token);
            int min = Integer.parseInt(matcher.group(1));
            int max = matcher.group(2) == null ? min : Integer.parseInt(matcher.group(2));
            if (min > max) throw new IllegalArgumentException("Reversed container range: " + token);
            ranges.add(new int[] { min, max });
        }
        return number -> ranges.stream().anyMatch(range -> number >= range[0] && number <= range[1]);
    }

    private static Set<String> words(String value) {
        return value.isBlank() ? Set.of() : Set.copyOf(Arrays.asList(value.trim().toLowerCase(Locale.ROOT).split("\\s+")));
    }

    private static String biomeName(String value) {
        ResourceLocation id = new ResourceLocation(value.toLowerCase(Locale.ROOT));
        if (Biome.REGISTRY.containsKey(id)) return id.toString();
        if (id.getNamespace().equals("minecraft")) {
            String legacy = id.getPath().replace("_", "");
            for (Biome biome : Biome.REGISTRY) {
                if (biome.getBiomeName().toLowerCase(Locale.ROOT).replace(" ", "").equals(legacy)) {
                    return biome.getRegistryName().toString();
                }
            }
        }
        throw new IllegalArgumentException("Unknown container biome: " + value);
    }

    private static List<Profession> professions(String value) {
        List<Profession> result = new ArrayList<>();
        for (String token : words(value)) {
            String entry = token.startsWith("minecraft:") ? token.substring("minecraft:".length()) : token;
            String[] parts = entry.split(":", -1);
            String name = parts[0].equals("blacksmith") ? "smith" : parts[0];
            int id = name.matches("[0-9]+") ? Integer.parseInt(name) : PROFESSIONS.indexOf(name);
            if (id >= 0 && id < PROFESSIONS.size() && parts.length <= 2) {
                List<Integer> careers = new ArrayList<>();
                if (parts.length == 2) {
                    for (String career : parts[1].split(",", -1)) {
                        int number = career.matches("[0-9]+") ? Integer.parseInt(career) : CAREERS.get(id).indexOf(career) + 1;
                        if (number < 1) throw new IllegalArgumentException("Invalid villager career: " + token);
                        careers.add(number);
                    }
                }
                result.add(new Profession(new ResourceLocation(PROFESSIONS.get(id)), List.copyOf(careers)));
            } else if (parts.length >= 2 && parts.length <= 3) {
                List<Integer> careers = parts.length == 2 ? List.of() : Arrays.stream(parts[2].split(",", -1)).map(Integer::parseInt).toList();
                if (careers.stream().anyMatch(career -> career < 1)) throw new IllegalArgumentException("Invalid villager career: " + token);
                result.add(new Profession(new ResourceLocation(parts[0], parts[1]), careers));
            } else {
                throw new IllegalArgumentException("Invalid villager profession: " + token);
            }
        }
        return List.copyOf(result);
    }

    record Profession(ResourceLocation id, List<Integer> careers) {
        boolean matches(ContainerSubject.Villager subject) {
            return id.equals(subject.profession()) && (careers.isEmpty() || careers.contains(subject.career()));
        }
    }
}
