package com.dhj.actinium.resourcepack.item;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/** Positions refer to the final pack order. Wildcards are stored once per type. */
final class CitRuleIndex {
    private static final int LINEAR_LIMIT = 3;
    private final CitRule[] rules;
    private final Map<CitRule.Type, Candidates> byType;

    private static final class Candidates {
        final IntList wildcards = new IntArrayList();
        final Map<Item, IntList> byItem = new HashMap<>();
    }

    CitRuleIndex(List<CitRule> ordered) {
        rules = ordered.toArray(CitRule[]::new);
        if (rules.length <= LINEAR_LIMIT) {
            byType = Map.of();
            return;
        }
        byType = new EnumMap<>(CitRule.Type.class);
        for (int i = 0; i < rules.length; i++) {
            CitRule rule = rules[i];
            Candidates candidates = byType.computeIfAbsent(rule.type(), type -> new Candidates());
            if (rule.items().isEmpty()) {
                candidates.wildcards.add(i);
            } else {
                for (Item item : rule.items()) {
                    candidates.byItem.computeIfAbsent(item, key -> new IntArrayList(1)).add(i);
                }
            }
        }
    }

    CitRule first(CitRule.Type type, ItemStack stack, CitConditions.Hand hand) {
        if (rules.length <= LINEAR_LIMIT) {
            for (CitRule rule : rules) {
                if (rule.type() == type && rule.matches(stack, hand)) return rule;
            }
            return null;
        }
        Candidates candidates = byType.get(type);
        if (candidates == null || stack.isEmpty()) return null;

        IntList wildcards = candidates.wildcards;
        IntList specific = candidates.byItem.getOrDefault(stack.getItem(), IntLists.EMPTY_LIST);
        int w = 0;
        int s = 0;
        while (w < wildcards.size() || s < specific.size()) {
            boolean useWildcard = s == specific.size()
                || w < wildcards.size() && wildcards.getInt(w) < specific.getInt(s);
            CitRule rule = rules[useWildcard ? wildcards.getInt(w++) : specific.getInt(s++)];
            if (rule.matches(stack, hand)) return rule;
        }
        return null;
    }
}
