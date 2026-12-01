package com.dhj.actinium.mixinterface.features.tesr;

import com.gtnewhorizons.angelica.rendering.items.ItemQuadWriter;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.item.ItemStack;

import java.util.List;

/** Exposes the renderer's typed calls without allocating a callback for each held item. */
public interface ItemRenderCalls extends ItemQuadWriter {
    /** Uses the renderer's existing item path when instancing declines the draw. */
    void actinium$renderItem(ItemStack stack, IBakedModel model);

    /** Preserves the renderer's quad emission and any injections into that method. */
    void actinium$renderQuads(BufferBuilder buffer, List<BakedQuad> quads, int color, ItemStack stack);

    /** Supplies the same tint table used by the renderer's quad path. */
    ItemColors actinium$itemColors();

    @Override
    default void renderQuads(BufferBuilder buffer, List<BakedQuad> quads, int color, ItemStack stack) {
        actinium$renderQuads(buffer, quads, color, stack);
    }
}
