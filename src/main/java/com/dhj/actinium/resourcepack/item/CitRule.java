package com.dhj.actinium.resourcepack.item;

import java.util.Map;
import java.util.Set;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

record CitRule(ResourceLocation source, int priority, int weight, int layer, Type type, Set<Item> items,
               CitConditions conditions, Map<String, ResourceLocation> textures, Map<String, ResourceLocation> models,
               CitGlint glint, CitAutoPotions.Image potionImage) {
    enum Type { ITEM, ARMOR, ELYTRA, ENCHANTMENT }

    static CitRule automaticPotion(ResourceLocation file, int priority, CitAutoPotions.Image image) {
        return new CitRule(file, priority, 0, 0, Type.ITEM, Set.of(image.item()), null, Map.of(), Map.of("", file), null, image);
    }

    boolean matches(ItemStack stack, CitConditions.Hand hand) {
        return matchLevel(stack, hand) >= 0;
    }

    int matchLevel(ItemStack stack, CitConditions.Hand hand) {
        if (stack.isEmpty() || !items.isEmpty() && !items.contains(stack.getItem())) return -1;
        if (potionImage != null) return potionImage.matches(stack) ? 1 : -1;
        return conditions.matchLevel(stack, hand);
    }

    int selectionGroup() {
        return potionImage == null ? 0 : potionImage.selectionGroup();
    }

    String sortPath() {
        String path = source.getPath();
        return path.startsWith("mcpatcher/") ? source.toString() : path.substring(0, path.lastIndexOf('/'));
    }

    String sortName() {
        String path = source.getPath();
        return path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.'));
    }
}
