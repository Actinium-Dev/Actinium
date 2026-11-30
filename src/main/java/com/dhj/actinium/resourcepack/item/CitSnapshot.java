package com.dhj.actinium.resourcepack.item;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

record CitSnapshot(List<CitRule> rules, Map<ResourceLocation, IBakedModel> models,
                   Map<ResourceLocation, TextureAtlasSprite> sprites, CitGlint.Settings glintSettings,
                   Set<Item> variantItems, Map<IBakedModel, ModelResourceLocation> baseLocations) {
    boolean vanillaGlint() {
        return glintSettings.vanilla();
    }

    CitRule first(CitRule.Type type, ItemStack stack, CitConditions.Hand hand) {
        for (CitRule rule : rules) if (rule.type() == type && rule.matches(stack, hand)) return rule;
        return null;
    }

    List<CitGlint.Layer> glints(ItemStack stack, CitConditions.Hand hand) {
        var layers = new TreeMap<Integer, CitGlint.Layer>();
        for (CitRule rule : rules) {
            if (rule.type() != CitRule.Type.ENCHANTMENT || layers.containsKey(rule.glint().layer())) continue;
            int level = rule.matchLevel(stack, hand);
            if (level >= 0) layers.put(rule.glint().layer(), new CitGlint.Layer(rule.glint(), Math.max(level, 1), rule.conditions().legacy()));
        }
        return layers.descendingMap().values().stream().limit(glintSettings.cap()).toList().reversed();
    }
}
