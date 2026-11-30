package com.dhj.actinium.resourcepack.item;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.init.Items;
import net.minecraft.item.ItemEnchantedBook;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

record CitConditions(Ranges damage, boolean percent, int mask, boolean legacy, Ranges count, Ranges enchantments,
                     Ranges levels, List<NbtMatch> nbt, Hand hand) {
    private static final Pattern NUMERIC_ENCHANTMENT = Pattern.compile("[0-9]+(?:-[0-9]*)?|-[0-9]+");
    private static final Logger LOGGER = LogManager.getLogger("Actinium/CIT");
    private static final int LEGACY_ENCHANTMENT_COUNT = 256;

    enum Hand { ANY, MAIN, OFF }

    static CitConditions parse(Properties properties, ResourceLocation file) {
        String damage = properties.getProperty("damage");
        List<NbtMatch> nbt = properties.stringPropertyNames().stream().filter(key -> key.startsWith("nbt.")).sorted()
            .map(key -> NbtMatch.parse(key.substring(4), properties.getProperty(key))).toList();
        boolean legacy = file.getPath().startsWith("mcpatcher/");
        return new CitConditions(conditionRange(damage, "damage", file), damage != null && damage.contains("%"),
            damage == null ? 0 : damageMask(properties, file, legacy ? 65535 : 0), legacy,
            conditionRange(properties.getProperty("stackSize"), "stackSize", file),
            conditionRange(properties.getProperty("enchantmentIDs"), "enchantmentIDs", file),
            conditionRange(properties.getProperty("enchantmentLevels"), "enchantmentLevels", file), nbt,
            Hand.valueOf(properties.getProperty("hand", "any").trim().toUpperCase(Locale.ROOT)));
    }

    private static Ranges conditionRange(String value, String key, ResourceLocation file) {
        if (value == null || value.isBlank() && file.getPath().startsWith("mcpatcher/")) return null;
        try {
            return Ranges.parse(key.equals("damage") ? value.replace("%", "") : value, key.equals("enchantmentIDs"));
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Ignoring {}={} in {}: {}", key, value, file, e.getMessage());
            return null;
        }
    }

    private static int damageMask(Properties properties, ResourceLocation file, int defaultMask) {
        String value = properties.getProperty("damageMask");
        if (value == null) return defaultMask;
        try {
            String mask = value.trim();
            return mask.startsWith("0x") || mask.startsWith("0X") || mask.startsWith("#")
                ? Integer.decode(mask) : Integer.parseInt(mask);
        } catch (NumberFormatException e) {
            LOGGER.warn("Ignoring damageMask={} in {}: {}", value, file, e.getMessage());
            return defaultMask;
        }
    }

    boolean matches(ItemStack stack, Hand activeHand) {
        if (hand != Hand.ANY && hand != activeHand || count != null && !count.contains(stack.getCount())) return false;
        if (damage != null) {
            int value = CitPotionDamage.of(stack);
            if (value < 0) return false;
            if (legacy && percent) {
                if (stack.getMaxDamage() == 0) return false;
                value = Math.min(100, (int) (100.0 * value / stack.getMaxDamage()));
            } else {
                if (mask != 0 || legacy) value &= mask;
                if (percent) value = (int) (100.0 * value / stack.getMaxDamage());
            }
            if (!damage.contains(value)) return false;
        }
        NBTTagCompound tag = stack.getTagCompound();
        if (hasEnchantmentFilter() && !matchesEnchantments(stack)) return false;
        for (NbtMatch match : nbt) if (!match.test(tag)) return false;
        return true;
    }

    boolean hasEnchantmentFilter() {
        return enchantments != null || levels != null;
    }

    private boolean matchesEnchantments(ItemStack stack) {
        NBTTagList entries = stack.getItem() == Items.ENCHANTED_BOOK
            ? ItemEnchantedBook.getEnchantments(stack) : stack.getEnchantmentTagList();
        if (legacy) return matchesLegacyEnchantments(stack, entries);
        boolean idMatch = enchantments == null;
        boolean levelMatch = levels == null;
        for (int i = 0; i < entries.tagCount(); i++) {
            NBTTagCompound entry = entries.getCompoundTagAt(i);
            idMatch = idMatch || enchantments.contains(entry.getShort("id"));
            levelMatch = levelMatch || levels.contains(entry.getShort("lvl"));
            if (idMatch && levelMatch) return true;
        }
        return false;
    }

    private boolean matchesLegacyEnchantments(ItemStack stack, NBTTagList entries) {
        int[] byId = null;
        int total = 0;
        for (int i = 0; i < entries.tagCount(); i++) {
            NBTTagCompound entry = entries.getCompoundTagAt(i);
            int id = entry.getShort("id");
            int level = entry.getShort("lvl");
            if (id < 0 || id >= LEGACY_ENCHANTMENT_COUNT || level <= 0) continue;
            if (enchantments != null) {
                if (byId == null) byId = new int[LEGACY_ENCHANTMENT_COUNT];
                byId[id] += level;
            }
            total += level;
        }
        if (total == 0) return enchantments == null && stack.hasEffect() && levels.contains(1);
        if (enchantments == null) return levels.contains(total);
        for (int id = 0; id < byId.length; id++) {
            if ((levels == null ? byId[id] > 0 : levels.contains(byId[id])) && enchantments.contains(id)) return true;
        }
        return false;
    }

    record Ranges(List<Span> spans) {
        static Ranges parse(String source, boolean namedEnchantments) {
            List<Span> ranges = new ArrayList<>();
            for (String token : source.trim().split("[,\\s]+")) {
                if (token.isEmpty()) continue;
                if (namedEnchantments && !NUMERIC_ENCHANTMENT.matcher(token).matches()) {
                    Enchantment enchantment = Enchantment.REGISTRY.getObject(new ResourceLocation(token));
                    if (enchantment == null) throw new IllegalArgumentException("Unknown enchantment: " + token);
                    int id = Enchantment.getEnchantmentID(enchantment);
                    ranges.add(new Span(id, id));
                    continue;
                }
                int dash = token.indexOf('-');
                if (dash < 0) {
                    int value = Integer.parseInt(token);
                    ranges.add(new Span(value, value));
                } else {
                    if (dash != token.lastIndexOf('-') || token.equals("-")) throw new IllegalArgumentException("Invalid interval: " + token);
                    int min = dash == 0 ? 0 : Integer.parseInt(token.substring(0, dash));
                    int max = dash == token.length() - 1 ? 65535 : Integer.parseInt(token.substring(dash + 1));
                    ranges.add(new Span(Math.min(min, max), Math.max(min, max)));
                }
            }
            return new Ranges(List.copyOf(ranges));
        }

        boolean contains(int value) {
            return spans.stream().anyMatch(span -> value >= span.min && value <= span.max);
        }
    }

    record Span(int min, int max) {}

    record NbtMatch(String[] path, Predicate<String> value, boolean negated) {
        static NbtMatch parse(String path, String value) {
            boolean negated = value.startsWith("!");
            String text = negated ? value.substring(1) : value;
            int colon = text.indexOf(':');
            String mode = colon < 0 ? "" : text.substring(0, colon);
            String expression = colon < 0 ? text : text.substring(colon + 1);
            Predicate<String> predicate = switch (mode) {
                case "regex" -> Pattern.compile(expression).asMatchPredicate();
                case "iregex" -> Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).asMatchPredicate();
                case "pattern" -> glob(expression, 0);
                case "ipattern" -> glob(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                default -> text::equals;
            };
            return new NbtMatch(path.split("\\.", -1), predicate, negated);
        }

        private static Predicate<String> glob(String text, int flags) {
            StringBuilder regex = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '*') regex.append(".*");
                else if (c == '?') regex.append('.');
                else regex.append(Pattern.quote(String.valueOf(c)));
            }
            return Pattern.compile(regex.toString(), flags | Pattern.DOTALL).asMatchPredicate();
        }

        boolean test(NBTBase tag) {
            return matches(tag, 0) != negated;
        }

        private boolean matches(NBTBase tag, int part) {
            if (tag == null) return false;
            if (part == path.length) {
                if (tag instanceof NBTTagString string) return value.test(string.getString());
                if (tag instanceof NBTPrimitive number) {
                    String numeric = switch (number.getId()) {
                        case 1, 2, 3, 4 -> Long.toString(number.getLong());
                        case 5 -> Float.toString(number.getFloat());
                        default -> Double.toString(number.getDouble());
                    };
                    return value.test(numeric) || number.getId() == 3 && value.test(String.format(Locale.ROOT, "#%06x", number.getInt()));
                }
                return value.test(tag.toString());
            }
            String key = path[part];
            if (tag instanceof NBTTagCompound compound) {
                if (key.equals("*")) return compound.getKeySet().stream().anyMatch(child -> matches(compound.getTag(child), part + 1));
                return matches(compound.getTag(key), part + 1);
            }
            if (tag instanceof NBTTagList list) {
                if (key.equals("count") && part + 1 == path.length) return value.test(Integer.toString(list.tagCount()));
                if (key.equals("*")) {
                    for (int i = 0; i < list.tagCount(); i++) if (matches(list.get(i), part + 1)) return true;
                } else if (key.matches("[0-9]{1,9}")) {
                    int index = Integer.parseInt(key);
                    return index < list.tagCount() && matches(list.get(index), part + 1);
                }
            }
            return false;
        }
    }
}
