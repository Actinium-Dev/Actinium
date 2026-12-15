package com.dhj.actinium.gui;

import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Keeps entity edits local to the screen until the user accepts them. */
final class EntityLightSelection {
    record Entry(String id, String name, String modId, String searchText) {
        Entry(ResourceLocation id, String name, String className) {
            this(id.toString(), name, id.getNamespace(), (name + " " + id + " " + className).toLowerCase(Locale.ROOT));
        }
    }

    private final List<Entry> entries;
    private final Set<String> disabled;

    EntityLightSelection(List<Entry> entries, Set<String> disabled) {
        this.entries = entries;
        this.disabled = new HashSet<>(disabled);
    }

    int size() {
        return entries.size();
    }

    boolean enabled(Entry entry) {
        return !disabled.contains(entry.id());
    }

    Set<String> disabledIds() {
        return Set.copyOf(disabled);
    }

    void setEnabled(List<Entry> targets, boolean enabled) {
        for (Entry entry : targets) {
            if (enabled) {
                disabled.remove(entry.id());
            } else {
                disabled.add(entry.id());
            }
        }
    }

    List<Entry> matching(String query) {
        if (query.isBlank()) return entries;

        List<String> mods = new ArrayList<>();
        List<String> terms = new ArrayList<>();
        boolean on = false;
        boolean off = false;
        for (String token : query.strip().toLowerCase(Locale.ROOT).split("\\s+")) {
            switch (token) {
                case "$on" -> on = true;
                case "$off" -> off = true;
                default -> {
                    if (token.startsWith("@") && token.length() > 1) {
                        mods.add(token.substring(1));
                    } else {
                        terms.add(token);
                    }
                }
            }
        }

        List<Entry> matches = new ArrayList<>();
        for (Entry entry : entries) {
            if (on != off && enabled(entry) != on) continue;
            if (!mods.isEmpty() && mods.stream().noneMatch(entry.modId()::startsWith)) continue;
            if (terms.isEmpty() || terms.stream().allMatch(entry.searchText()::contains)) {
                matches.add(entry);
            }
        }
        return matches;
    }
}
