package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.PackNbtRule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.init.Items;
import net.minecraft.item.ItemEnchantedBook;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

record CitConditions(Ranges damage, boolean percent, int mask, boolean legacy, Ranges count, Ranges enchantments,
                     Ranges levels, List<PackNbtRule> nbt, Hand hand) {
    private static final Pattern NUMERIC_ENCHANTMENT = Pattern.compile("[0-9]+(?:-[0-9]*)?|-[0-9]+");
    private static final Logger LOGGER = LogManager.getLogger("Actinium/CIT");
    private static final int LEGACY_ENCHANTMENT_COUNT = 256;

    enum Hand { ANY, MAIN, OFF }

    static CitConditions parse(Properties properties, ResourceLocation file) {
        String damage = properties.getProperty("damage");
        boolean legacy = file.getPath().startsWith("mcpatcher/");
        List<PackNbtRule> nbt = properties.stringPropertyNames().stream().filter(key -> key.startsWith("nbt.")).sorted()
            .map(key -> PackNbtRule.parseItem(key.substring(4), properties.getProperty(key), legacy)).toList();
        return new CitConditions(conditionRange(damage, "damage", file), damage != null && damage.contains("%"),
            damage == null ? 0 : damageMask(properties, file, legacy ? 65535 : 0), legacy,
            conditionRange(properties.getProperty("stackSize"), "stackSize", file),
            conditionRange(properties.getProperty("enchantmentIDs"), "enchantmentIDs", file),
            conditionRange(properties.getProperty("enchantmentLevels"), "enchantmentLevels", file), nbt,
            parseHand(properties.getProperty("hand", "any"), file));
    }

    private static Hand parseHand(String value, ResourceLocation file) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "any" -> Hand.ANY;
            case "main" -> Hand.MAIN;
            case "off" -> Hand.OFF;
            default -> {
                LOGGER.warn("Ignoring hand={} in {}", value, file);
                yield Hand.ANY;
            }
        };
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
        return matchLevel(stack, activeHand) >= 0;
    }

    /** A negative level rejects the rule. Unrestricted matches have unit weight. */
    int matchLevel(ItemStack stack, Hand activeHand) {
        if (hand != Hand.ANY && hand != activeHand || count != null && !count.contains(stack.getCount())) return -1;
        if (damage != null) {
            int value = CitPotionDamage.of(stack);
            if (value < 0) return -1;
            if (legacy && percent) {
                if (stack.getMaxDamage() == 0) return -1;
                value = Math.min(100, (int) (100.0 * value / stack.getMaxDamage()));
            } else {
                if (mask != 0 || legacy) value &= mask;
                if (percent) value = (int) (100.0 * value / stack.getMaxDamage());
            }
            if (!damage.contains(value)) return -1;
        }
        NBTTagCompound tag = stack.getTagCompound();
        for (PackNbtRule match : nbt) if (!match.test(tag)) return -1;
        return hasEnchantmentFilter() ? enchantmentLevel(stack) : 1;
    }

    boolean hasEnchantmentFilter() {
        return enchantments != null || levels != null;
    }

    static NBTTagList enchantmentEntries(ItemStack stack) {
        return stack.getItem() == Items.ENCHANTED_BOOK
            ? ItemEnchantedBook.getEnchantments(stack) : stack.getEnchantmentTagList();
    }

    private int enchantmentLevel(ItemStack stack) {
        NBTTagList entries = enchantmentEntries(stack);
        if (legacy) return legacyEnchantmentLevel(stack, entries);
        boolean idMatch = enchantments == null;
        boolean levelMatch = levels == null;
        for (int i = 0; i < entries.tagCount(); i++) {
            NBTTagCompound entry = entries.getCompoundTagAt(i);
            idMatch = idMatch || enchantments.contains(entry.getShort("id"));
            levelMatch = levelMatch || levels.contains(entry.getShort("lvl"));
            if (idMatch && levelMatch) return 1;
        }
        return -1;
    }

    private int legacyEnchantmentLevel(ItemStack stack, NBTTagList entries) {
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
        if (total == 0) return enchantments == null && stack.hasEffect() && levels.contains(1) ? 1 : -1;
        if (enchantments == null) return levels.contains(total) ? total : -1;
        int highest = -1;
        for (int id = 0; id < byId.length; id++) {
            if (byId[id] > highest && (levels == null ? byId[id] > 0 : levels.contains(byId[id])) && enchantments.contains(id)) {
                highest = byId[id];
            }
        }
        return highest;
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
}
