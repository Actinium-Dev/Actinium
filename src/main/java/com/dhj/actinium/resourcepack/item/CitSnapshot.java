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

record CitSnapshot(CitRuleIndex rules, CitGlintRules glintRules, Map<ResourceLocation, IBakedModel> models,
                   Map<ResourceLocation, TextureAtlasSprite> sprites, CitGlint.Settings glintSettings,
                   Set<Item> variantItems, Map<IBakedModel, ModelResourceLocation> baseLocations) {
    CitSnapshot(List<CitRule> rules, CitGlintRules glintRules, Map<ResourceLocation, IBakedModel> models,
                Map<ResourceLocation, TextureAtlasSprite> sprites, CitGlint.Settings glintSettings,
                Set<Item> variantItems, Map<IBakedModel, ModelResourceLocation> baseLocations) {
        this(new CitRuleIndex(rules), glintRules, models, sprites, glintSettings, variantItems, baseLocations);
    }

    boolean vanillaGlint() {
        return glintSettings.vanilla();
    }

    CitRule first(CitRule.Type type, ItemStack stack, CitConditions.Hand hand) {
        return rules.first(type, stack, hand);
    }

    List<CitGlint.Layer> glints(ItemStack stack, CitConditions.Hand hand) {
        return glintRules.select(stack, hand, glintSettings.cap());
    }
}
