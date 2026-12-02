package com.dhj.actinium.resourcepack.item;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagList;

/** G5 selects the first rule indexed for each enchantment. MCPatcher selects one rule per layer. */
final class CitGlintRules {
    private static final Comparator<CitRule> MODERN_ORDER = Comparator
        .comparingInt((CitRule rule) -> rule.glint().layer())
        .thenComparing(Comparator.comparingInt(CitRule::weight).reversed())
        .thenComparing(rule -> directory(rule.source().getPath()))
        .thenComparing(rule -> name(rule.source().getPath()))
        .thenComparing(Comparator.comparingInt(CitRule::priority).reversed())
        .thenComparing(CitRule::source);
    private final List<CitRule> legacy;
    private final CitRule[] modern;

    CitGlintRules(List<CitRule> rules) {
        var glints = rules.stream().filter(rule -> rule.type() == CitRule.Type.ENCHANTMENT).toList();
        legacy = glints.stream().filter(rule -> rule.conditions().legacy()).toList();
        var ordered = glints.stream().filter(rule -> !rule.conditions().legacy()).sorted(MODERN_ORDER).toList();
        modern = new CitRule[ordered.isEmpty() ? 0 : 256];
        for (CitRule rule : ordered) {
            for (int id = 0; id < modern.length; id++) {
                if (modern[id] == null && rule.conditions().enchantments().contains(id)) modern[id] = rule;
            }
        }
    }

    private static String directory(String path) {
        return path.substring(0, path.lastIndexOf('/'));
    }

    private static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1, path.length() - ".properties".length());
    }

    List<CitGlint.Layer> select(ItemStack stack, CitConditions.Hand hand, int cap) {
        if (stack.isEmpty() || (legacy.isEmpty() && modern.length == 0)) return List.of();
        var result = new ArrayList<CitGlint.Layer>();
        if (!legacy.isEmpty() && cap > 0) {
            var layers = new TreeMap<Integer, CitGlint.Layer>();
            for (CitRule rule : legacy) {
                if (layers.containsKey(rule.glint().layer())) continue;
                int level = rule.matchLevel(stack, hand);
                if (level >= 0) layers.put(rule.glint().layer(), new CitGlint.Layer(rule.glint(), Math.max(level, 1), true));
            }
            while (layers.size() > cap) layers.pollFirstEntry();
            result.addAll(layers.values());
        }
        if (modern.length > 0) {
            NBTTagList entries = CitConditions.enchantmentEntries(stack);
            BitSet visited = new BitSet();
            for (int i = 0; i < entries.tagCount(); i++) {
                int id = entries.getCompoundTagAt(i).getShort("id");
                if (id < 0 || id >= modern.length || modern[id] == null || visited.get(id)) continue;
                visited.set(id);
                CitRule rule = modern[id];
                if (rule.matches(stack, hand)) result.add(new CitGlint.Layer(rule.glint(), 1, false));
            }
        }
        return result;
    }
}
