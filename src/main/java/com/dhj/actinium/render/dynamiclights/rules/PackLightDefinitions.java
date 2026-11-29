package com.dhj.actinium.render.dynamiclights.rules;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

import com.dhj.actinium.api.dynamiclights.ItemLightSource;
import com.dhj.actinium.api.dynamiclights.ItemLightSource.StaticItemLightSource;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Publishes item and entity pack definitions together after resource parsing completes. */
public final class PackLightDefinitions {
    private static final Logger LOGGER = LogManager.getLogger(PackLightDefinitions.class);
    private static volatile Definitions active = new Definitions(Map.of(), Map.of());

    private PackLightDefinitions() {
    }

    public static void reload(ResourcePackIndex index) {
        Map<Item, ItemLightSource> items = new HashMap<>(ItemLightDefinitions.load(index));
        Map<Item, Integer> itemPriorities = new HashMap<>();
        items.forEach((item, source) -> itemPriorities.put(item, index.priority(new ResourceLocation(
                source.id().getNamespace(), source.id().getPath() + ".json"))));
        Map<Class<? extends Entity>, Integer> entities = new HashMap<>();
        var paths = index.manager().getResourceDomains().stream()
                .map(namespace -> new ResourceLocation(namespace, "optifine/dynamic_lights.properties"))
                .sorted(Comparator.<ResourceLocation>comparingInt(index::priority)
                        .thenComparing(ResourceLocation::toString)).toList();
        for (ResourceLocation path : paths) {
            try {
                Properties values = index.readProperties(path);
                Map<Item, Integer> configuredItems = parse(values.getProperty("items", ""), path, id -> {
                    Item item = Item.REGISTRY.getObject(id);
                    return item == Items.AIR ? null : item;
                });
                int priority = index.priority(path);
                configuredItems.forEach((item, level) -> {
                    if (priority >= itemPriorities.getOrDefault(item, -1)) {
                        items.put(item, new StaticItemLightSource(path, item, level));
                        itemPriorities.put(item, priority);
                    }
                });
                entities.putAll(parse(values.getProperty("entities", ""), path,
                        id -> EntityList.getClassFromName(id.toString())));
            } catch (FileNotFoundException e) {
                LOGGER.debug("No dynamic light configuration at {}", path);
            } catch (IOException | IllegalArgumentException e) {
                LOGGER.warn("Failed to load dynamic light rules {}", path, e);
            }
        }
        active = new Definitions(Map.copyOf(items), Map.copyOf(entities));
    }

    public static ItemLightSource item(Item item) {
        return active.items.get(item);
    }

    /** Returns -1 when the pack leaves this exact entity class to the built-in rules. */
    public static int entity(Entity entity) {
        return active.entities.getOrDefault(entity.getClass(), -1);
    }

    private static <T> Map<T, Integer> parse(String text, ResourceLocation path, Function<ResourceLocation, T> lookup) {
        Map<T, Integer> result = new HashMap<>();
        for (String entry : text.trim().split("\\s+")) {
            if (entry.isEmpty()) {
                continue;
            }
            String[] parts = entry.split(":", -1);
            try {
                if (parts.length != 2 || parts[0].isEmpty()) {
                    throw new IllegalArgumentException("Expected name:level");
                }
                int level = Integer.parseInt(parts[1]);
                if (level < 0 || level > 15) {
                    throw new IllegalArgumentException("Light level must be between 0 and 15");
                }
                var id = new ResourceLocation(path.getNamespace(), parts[0]);
                T object = lookup.apply(id);
                if (object == null) {
                    throw new IllegalArgumentException("Unknown registry entry " + id);
                }
                result.put(object, level);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Invalid dynamic light entry '{}' in {}: {}", entry, path, e.getMessage());
            }
        }
        return result;
    }

    private record Definitions(Map<Item, ItemLightSource> items, Map<Class<? extends Entity>, Integer> entities) {
    }
}
