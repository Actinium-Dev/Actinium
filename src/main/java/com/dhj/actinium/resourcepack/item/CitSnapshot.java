package com.dhj.actinium.resourcepack.item;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

record CitSnapshot(List<CitRule> rules, CitGlintRules glintRules, Map<ResourceLocation, IBakedModel> models,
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
        return glintRules.select(stack, hand, glintSettings.cap());
    }
}
