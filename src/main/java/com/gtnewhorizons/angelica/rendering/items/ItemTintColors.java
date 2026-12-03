package com.gtnewhorizons.angelica.rendering.items;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.item.ItemStack;

/** Resolves the dynamic tint used by RenderItem without changing its alpha or anaglyph rules. */
public final class ItemTintColors {
    private ItemTintColors() {}

    /** Returns the current stack's ARGB tint, or the supplied color for an untinted quad. */
    public static int resolve(ItemColors itemColors, int tintIndex, int color, ItemStack stack) {
        if (color != -1 || tintIndex == -1 || stack == null || stack.isEmpty()) return color;
        int resolved = itemColors.colorMultiplier(stack, tintIndex);
        if (EntityRenderer.anaglyphEnable) resolved = TextureUtil.anaglyphColor(resolved);
        return resolved | 0xFF000000;
    }

    /** Converts RenderItem's ARGB auxiliary color to the instance layout's ABGR representation. */
    public static int toAbgr(int argb) {
        return (argb & 0xFF00FF00) | ((argb & 255) << 16) | ((argb >>> 16) & 255);
    }
}
