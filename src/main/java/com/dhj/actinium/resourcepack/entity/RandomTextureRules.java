package com.dhj.actinium.resourcepack.entity;

import com.dhj.actinium.resourcepack.LegacyBiomeConditions;
import com.dhj.actinium.resourcepack.LegacyIntRange;
import com.dhj.actinium.resourcepack.PackNameMatcher;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.world.biome.Biome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.NavigableSet;
import java.util.Properties;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

final class RandomTextureRules {
    private static final Pattern RANGE = Pattern.compile("(-?\\d+)(?:-(-?\\d+))?");
    private static final Pattern RULE = Pattern.compile("(?:skins|textures)\\.(\\d+)");
    private static final List<String> VANILLA_PROFESSIONS = List.of("farmer", "librarian", "priest", "smith", "butcher", "nitwit");
    private static final List<List<String>> VANILLA_CAREERS = List.of(
        List.of("farmer", "fisherman", "shepherd", "fletcher"), List.of("librarian", "cartographer"), List.of("cleric"),
        List.of("armor", "weapon", "tool"), List.of("butcher", "leather"), List.of("nitwit"));

    /** Identifies which entity-specific conditions are applicable to a render subject. */
    enum Kind {
        VILLAGER, WOLF, LIVING, OTHER
    }

    record Subject(int seed, Biome biome, int height, String name, String profession, int career,
                   String color, float health, float maxHealth, long dayTime, int moon,
                   String weather, int size, boolean baby, Kind kind) {
        int healthValue(boolean percent) {
            int current = (int) health;
            int maximum = (int) maxHealth;
            return percent && maximum > 0 ? (int) ((long) current * 100 / maximum) : current;
        }
    }

    private record Range(int min, int max) {
        boolean contains(double value) { return value >= min && value <= max; }
    }

    private record Profession(String id, List<Integer> careers) {
        boolean matches(Subject s) {
            return id.equals(s.profession) && (careers.isEmpty() || careers.contains(s.career));
        }
    }

    private record Choice(int[] textures, long[] weights, long total) {
        int select(int seed) {
            if (weights == null) return textures[Math.floorMod(seed, textures.length)];
            long value = Math.floorMod(seed, total);
            for (int i = 0; i < weights.length; i++) {
                if (value < weights[i]) return textures[i];
            }
            throw new IllegalStateException("Invalid cumulative texture weights");
        }
    }

    private record Rule(boolean legacy, Choice choice, Predicate<Biome> biomes, List<Range> heights,
                        Predicate<String> name, List<Profession> professions, Set<String> colors, boolean wolfColors,
                        List<Range> health, boolean percent, List<Range> times, List<Range> moons,
                        Set<String> weather, List<Range> sizes, Boolean baby) {
        boolean matches(Subject s) {
            if (biomes != null && !biomes.test(s.biome)) return false;
            if (!contains(heights, s.height)) return false;
            if (name != null && !name.test(s.name)) return false;
            if ((legacy || s.kind == Kind.VILLAGER) && !professions.isEmpty()
                    && professions.stream().noneMatch(profession -> profession.matches(s))) return false;
            if ((!wolfColors || s.kind == Kind.WOLF) && colors != null
                    && (s.color == null || !colors.contains(s.color))) return false;
            if (!contains(health, s.healthValue(percent))) return false;
            if (baby != null && (legacy || s.kind != Kind.OTHER) && baby != s.baby) return false;
            return contains(times, s.dayTime) && contains(moons, s.moon) && contains(sizes, s.size)
                && (weather == null || weather.contains(s.weather));
        }

    }

    private final List<Rule> rules;
    private final Choice variants;

    private RandomTextureRules(List<Rule> rules, Choice variants) {
        this.rules = List.copyOf(rules);
        this.variants = variants;
    }

    static RandomTextureRules parse(Properties properties, NavigableSet<Integer> available, boolean legacy, Consumer<String> warn) {
        if (properties == null) return new RandomTextureRules(List.of(), new Choice(available.stream().mapToInt(Integer::intValue).toArray(), null, 0));
        var ids = new TreeSet<Integer>();
        for (String key : properties.stringPropertyNames()) {
            var matcher = RULE.matcher(key);
            if (matcher.matches()) {
                try {
                    ids.add(Integer.parseInt(matcher.group(1)));
                } catch (NumberFormatException e) {
                    warn.accept("Invalid rule number: " + key);
                }
            }
        }
        List<Rule> rules = new ArrayList<>();
        for (int id : ids) {
            try {
                String suffix = "." + id;
                Consumer<String> ruleWarning = message -> warn.accept("Rule " + id + ": " + message);
                String skins = properties.getProperty("textures" + suffix, properties.getProperty("skins" + suffix)).trim();
                int[] choices = switch (skins) {
                    case "*", "all", "any" -> available.stream().mapToInt(Integer::intValue).toArray();
                    default -> indices(skins, available, legacy, ruleWarning);
                };
                String heights = properties.getProperty("heights" + suffix);
                List<Range> height = conditionRanges(heights, legacy, ruleWarning);
                if ((legacy ? heights == null : height == null)
                        && (properties.containsKey("minHeight" + suffix) || properties.containsKey("maxHeight" + suffix))) {
                    height = heightBounds(properties, suffix, legacy, ruleWarning);
                }
                String name = properties.getProperty("name" + suffix);
                String health = properties.getProperty("health" + suffix);
                String healthValue = health == null ? null : health.replace("%", "");
                List<Range> healthRange = legacy && healthValue != null ? ranges(healthValue)
                        : conditionRanges(healthValue, legacy, ruleWarning);
                boolean wolfColors = !legacy && properties.containsKey("collarColors" + suffix);
                Set<String> colors = colors(properties.getProperty("collarColors" + suffix,
                        properties.getProperty("colors" + suffix)), wolfColors);
                rules.add(new Rule(legacy, choice(choices, properties.getProperty("weights" + suffix), legacy, warn),
                    LegacyBiomeConditions.parse(properties.getProperty("biomes" + suffix), warn), height,
                    name == null ? null : nameMatcher(name, legacy),
                    professions(properties.getProperty("professions" + suffix, "")), colors, wolfColors,
                    healthRange, health != null && health.contains("%"),
                    conditionRanges(properties.getProperty("dayTime" + suffix), legacy, ruleWarning),
                    conditionRanges(properties.getProperty("moonPhase" + suffix), legacy, ruleWarning),
                    weather(properties.getProperty("weather" + suffix), legacy, ruleWarning),
                    conditionRanges(properties.getProperty("sizes" + suffix), legacy, ruleWarning),
                    baby(properties.getProperty("baby" + suffix), legacy, ruleWarning)));
            } catch (IllegalArgumentException e) {
                warn.accept("Invalid rule " + id + ": " + e.getMessage());
            }
        }
        return new RandomTextureRules(rules, null);
    }

    int select(Subject subject) {
        for (Rule rule : rules) {
            if (rule.matches(subject)) return rule.choice.select(subject.seed);
        }
        return variants == null ? 1 : variants.select(subject.seed);
    }

    boolean usesCareer() {
        return rules.stream().anyMatch(rule -> rule.professions.stream().anyMatch(p -> !p.careers.isEmpty()));
    }

    private static List<Profession> professions(String value) {
        List<Profession> result = new ArrayList<>();
        for (String token : words(value)) {
            String entry = token.startsWith("minecraft:") ? token.substring("minecraft:".length()) : token;
            String[] parts = entry.split(":", -1);
            String name = parts[0].equals("blacksmith") ? "smith" : parts[0];
            int id = name.matches("[0-9]+") ? Integer.parseInt(name) : VANILLA_PROFESSIONS.indexOf(name);
            if (id >= 0 && id < VANILLA_PROFESSIONS.size() && parts.length <= 2) {
                List<Integer> careers = new ArrayList<>();
                if (parts.length == 2) {
                    for (String career : parts[1].split(",", -1)) {
                        int namedCareer = VANILLA_CAREERS.get(id).indexOf(career);
                        int careerId = namedCareer >= 0 ? namedCareer + 1 : Integer.parseInt(career);
                        if (careerId < 0) throw new IllegalArgumentException("Unknown villager career: " + token);
                        careers.add(careerId);
                    }
                }
                result.add(new Profession("minecraft:" + VANILLA_PROFESSIONS.get(id), List.copyOf(careers)));
            } else if (parts.length >= 2 && parts.length <= 3 && parts[0].matches("[a-z0-9_.-]+")
                    && parts[1].matches("[a-z0-9_./-]+")) {
                List<Integer> careers = parts.length == 2 ? List.of() : Arrays.stream(parts[2].split(",", -1))
                    .map(Integer::parseInt).toList();
                if (careers.stream().anyMatch(career -> career < 0)) throw new IllegalArgumentException("Invalid career ID: " + token);
                result.add(new Profession(parts[0] + ':' + parts[1], careers));
            } else {
                throw new IllegalArgumentException("Unknown villager profession: " + token);
            }
        }
        return List.copyOf(result);
    }

    private static List<Range> ranges(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<Range> ranges = new ArrayList<>();
        for (String token : value.trim().split("[ ,]+")) {
            var matcher = RANGE.matcher(token);
            if (!matcher.matches()) throw new IllegalArgumentException("Invalid range: " + token);
            int min = Integer.parseInt(matcher.group(1));
            int max = matcher.group(2) == null ? min : Integer.parseInt(matcher.group(2));
            if (min > max) throw new IllegalArgumentException("Reversed range: " + token);
            ranges.add(new Range(min, max));
        }
        return List.copyOf(ranges);
    }

    private static List<Range> textureRanges(String value, Consumer<String> warn) {
        List<Range> result = new ArrayList<>();
        for (String token : value.trim().split("[\\s,]+")) {
            if (token.isEmpty()) continue;
            try {
                boolean interval = token.contains("-");
                var bounds = new StringTokenizer(token, "-");
                if (bounds.countTokens() != (interval ? 2 : 1)) {
                    throw new IllegalArgumentException("Expected an index or interval");
                }
                int first = Integer.parseInt(bounds.nextToken());
                int last = interval ? Integer.parseInt(bounds.nextToken()) : first;
                if (first < 0 || first > last) throw new IllegalArgumentException("Expected ascending nonnegative indices");
                result.add(new Range(first, last));
            } catch (IllegalArgumentException e) {
                warn.accept("Invalid texture index: " + token + " (" + e.getMessage() + ")");
            }
        }
        return result;
    }

    private static List<Range> conditionRanges(String value, boolean legacy, Consumer<String> warn) {
        if (legacy) {
            List<Range> result = ranges(value);
            return result.isEmpty() ? null : result;
        }
        List<LegacyIntRange> result = LegacyIntRange.parse(value, warn);
        return result == null ? null : result.stream().map(range -> new Range(range.first(), range.last())).toList();
    }

    private static List<Range> heightBounds(Properties properties, String suffix, boolean legacy, Consumer<String> warn) {
        try {
            int min = Integer.parseInt(properties.getProperty("minHeight" + suffix, "0").trim());
            int max = Integer.parseInt(properties.getProperty("maxHeight" + suffix, legacy ? "255" : "256").trim());
            if (!legacy && (min < 0 || max < 0)) throw new IllegalArgumentException("Expected nonnegative height bounds");
            return List.of(legacy ? new Range(min, max) : new Range(Math.min(min, max), Math.max(min, max)));
        } catch (IllegalArgumentException e) {
            if (legacy) throw e;
            warn.accept("Invalid minHeight" + suffix + "/maxHeight" + suffix + ": " + e.getMessage());
            return null;
        }
    }

    private static boolean contains(List<Range> ranges, double value) {
        if (ranges == null) return true;
        for (Range range : ranges) if (range.contains(value)) return true;
        return false;
    }

    private static int[] indices(String value, NavigableSet<Integer> available, boolean legacy, Consumer<String> warn) {
        List<Integer> result = new ArrayList<>();
        for (Range range : legacy ? ranges(value) : textureRanges(value, warn)) {
            int first = legacy ? range.min : Math.max(1, range.min);
            int last = legacy ? range.max : Math.max(1, range.max);
            var present = available.subSet(first, true, last, true);
            if (present.size() != (long) last - first + 1) throw new IllegalArgumentException("Missing texture in " + range);
            if (!legacy && range.min == 0 && range.max >= 1) result.add(1);
            result.addAll(present);
        }
        return result.stream().mapToInt(Integer::intValue).toArray();
    }

    private static Choice choice(int[] textures, String weights, boolean legacy, Consumer<String> warn) {
        if (textures.length == 0) throw new IllegalArgumentException("Empty texture list");
        if (weights == null) return new Choice(textures, null, 0);
        long[] cumulative = new long[textures.length];
        int supplied = 0;
        for (String token : weights.trim().split("[\\s,]+")) {
            if (supplied == textures.length) break;
            if (legacy) {
                cumulative[supplied++] = token.matches("[0-9]+") ? Integer.parseInt(token) : 1;
            } else if (!token.isEmpty()) {
                var matcher = RANGE.matcher(token);
                if (matcher.matches()) {
                    int first = Integer.parseInt(matcher.group(1));
                    int last = matcher.group(2) == null ? first : Integer.parseInt(matcher.group(2));
                    if (first >= 0 && first <= last) {
                        for (long value = first; value <= last && supplied < textures.length; value++) {
                            cumulative[supplied++] = value;
                        }
                        continue;
                    }
                }
                warn.accept("Invalid texture weight: " + token);
            }
        }
        long missing = legacy ? 1 : supplied == 0 ? 0 : Arrays.stream(cumulative, 0, supplied).sum() / supplied;
        Arrays.fill(cumulative, supplied, textures.length, missing);
        if (legacy && Arrays.stream(cumulative).allMatch(weight -> weight == cumulative[0])) {
            return new Choice(textures, null, 0);
        }
        for (int i = 1; i < cumulative.length; i++) cumulative[i] += cumulative[i - 1];
        long total = cumulative[textures.length - 1];
        if (total == 0) {
            warn.accept("Zero sum of texture weights, using first texture");
            return new Choice(new int[]{textures[0]}, null, 0);
        }
        return new Choice(textures, cumulative, total);
    }

    private static Set<String> words(String value) {
        if (value.isBlank()) return Set.of();
        return Set.copyOf(Arrays.asList(value.trim().toLowerCase(Locale.ROOT).split("\\s+")));
    }

    private static Set<String> colors(String value, boolean wolfColors) {
        if (value == null) return null;
        Set<String> result = words(value);
        if (!wolfColors) return result.isEmpty() ? null : result;
        for (String color : result) {
            if (Arrays.stream(EnumDyeColor.values()).noneMatch(dye -> dye.getName().equals(color))) {
                throw new IllegalArgumentException("Invalid collar color: " + color);
            }
        }
        return result;
    }

    private static Set<String> weather(String value, boolean legacy, Consumer<String> warn) {
        if (value == null) return null;
        Set<String> result = words(value);
        if (legacy) return result.isEmpty() ? null : result;
        for (String token : result) {
            if (!token.equals("clear") && !token.equals("rain") && !token.equals("thunder")) {
                warn.accept("Invalid weather: " + token);
                return null;
            }
        }
        return result;
    }

    private static Boolean baby(String value, boolean legacy, Consumer<String> warn) {
        if (value == null) return null;
        String text = legacy ? value : value.trim().toLowerCase(Locale.ROOT);
        if (text.equals("true") || text.equals("false")) return Boolean.valueOf(text);
        if (legacy) throw new IllegalArgumentException("Invalid baby condition");
        warn.accept("Invalid baby condition: " + value);
        return null;
    }

    private static Predicate<String> nameMatcher(String value, boolean legacy) {
        if (!legacy) return PackNameMatcher.compile(value, true);
        boolean inverted = value.startsWith("!");
        Pattern pattern = legacyNamePattern(inverted ? value.substring(1) : value);
        return name -> (name != null && pattern.matcher(name).matches()) != inverted;
    }

    private static Pattern legacyNamePattern(String value) {
        int colon = value.indexOf(':');
        if (colon < 0) return Pattern.compile(Pattern.quote(value));
        String pattern = value.substring(colon + 1);
        return switch (value.substring(0, colon)) {
            case "regex" -> Pattern.compile(pattern);
            case "iregex" -> Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            case "pattern", "ipattern" -> {
                StringBuilder regex = new StringBuilder();
                for (int i = 0; i < pattern.length(); i++) {
                    char ch = pattern.charAt(i);
                    regex.append(ch == '*' ? ".*" : ch == '?' ? "." : Pattern.quote(String.valueOf(ch)));
                }
                yield Pattern.compile(regex.toString(), value.startsWith("i") ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
            }
            default -> Pattern.compile(Pattern.quote(value));
        };
    }
}
