package com.dhj.actinium.resourcepack.color;

import net.minecraft.block.Block;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Published color data; all lookups can be performed by chunk workers. */
record ColorSnapshot(Map<String, Integer> colors, Map<String, ColorPalette> palettes,
                     Map<Block, List<BlockColorRule>> blocks, Map<Integer, LightmapPalette.Weather> lightmaps,
                     float xpPeriod) {
    ColorSnapshot {
        colors = Map.copyOf(colors);
        palettes = Map.copyOf(palettes);
        blocks = blocks.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> List.copyOf(e.getValue())));
        lightmaps = Map.copyOf(lightmaps);
    }

    int spawnEgg(ItemStack stack, int tint, int original) {
        var entity = ItemMonsterPlacer.getNamedIdFrom(stack);
        if (entity == null) return original;
        String prefix = tint == 0 ? "egg.shell." : "egg.spots.";
        return colors.getOrDefault(prefix + entity, colors.getOrDefault(prefix + entity.getPath(), original));
    }
}
