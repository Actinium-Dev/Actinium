package com.dhj.actinium.render;

import com.dhj.actinium.compat.batch.celeritasextra.CeleritasExtraBatchCompatibility;
import com.dhj.actinium.compat.batch.pulsar.PulsarBatchCompatibility;
import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.render.terrain.sprite.SpriteUtil;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.rendering.items.ItemModelGeometry;
import com.gtnewhorizons.angelica.rendering.tesr.FlattenedItemLighting;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import org.lwjgl.opengl.GL11;

import java.util.List;

/** Reuses stable item samples before selecting the existing lit-item drawing paths. */
public final class FastLitItemRenderer {
    private static final ThreadLocal<ObjectArrayList<BakedQuad>> QUADS = ThreadLocal.withInitial(ObjectArrayList::new);

    private FastLitItemRenderer() {}

    /** Returns true once this invocation has rendered, including a model with no quads. */
    public static boolean render(RenderItem renderItem, IBakedModel model, int color, ItemStack stack) {
        if (IrisApi.getInstance().isShaderPackInUse() || !ActiniumRuntimeOptions.useFastLitItemRendering()) return false;
        final boolean stable = FastLitItemDisplayListCache.isStableModel(model)
            && !PulsarBatchCompatibility.requiresVertexTint() && !CeleritasExtraBatchCompatibility.active();
        final ItemModelGeometry geometry = stable ? DroppedItemInstancer.modelGeometry(model) : null;
        final ObjectArrayList<BakedQuad> borrowed;
        final List<BakedQuad> quads;
        if (geometry != null) {
            borrowed = null;
            quads = geometry.quads();
            if (!geometry.simpleLit()) return false;
        } else {
            borrowed = QUADS.get();
            borrowed.clear();
            for (EnumFacing facing : EnumFacing.VALUES) borrowed.addAll(model.getQuads(null, facing, 0L));
            borrowed.addAll(model.getQuads(null, null, 0L));
            quads = borrowed;
            if (!simpleLit(quads)) {
                borrowed.clear();
                return false;
            }
        }
        if (quads.isEmpty()) return true;
        final boolean vertexAlphaScaled = ItemVertexAlphaOverrides.isActive();
        try {
            final FastLitItemDisplayListCache.CachedDisplayList cached = geometry != null && !vertexAlphaScaled
                && ActiniumRuntimeOptions.useFastLitItemDisplayLists() && !FlattenedItemLighting.applies()
                ? FastLitItemDisplayListCache.getOrCompile(renderItem, model, geometry, color, stack) : null;
            if (cached != null) {
                cached.render();
            } else {
                final Tessellator tessellator = Tessellator.getInstance();
                final BufferBuilder buffer = tessellator.getBuffer();
                buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
                final boolean raw = color == -1 && (geometry != null ? geometry.rawUntinted() : rawQuads(quads, color));
                if (!vertexAlphaScaled && raw) appendRaw(buffer, quads, geometry);
                else renderItem.renderQuads(buffer, quads, color, stack);
                if (geometry == null && !vertexAlphaScaled && color == -1) {
                    DroppedItemInstancer.drawLitItem(tessellator, stack, model);
                } else {
                    tessellator.draw();
                }
            }
            return true;
        } finally {
            if (borrowed != null) borrowed.clear();
        }
    }

    private static boolean simpleLit(List<BakedQuad> quads) {
        for (BakedQuad quad : quads) {
            if (!quad.shouldApplyDiffuseLighting()
                || quad.getFormat() != DefaultVertexFormats.ITEM && quad.getFormat().hasUvOffset(1)) return false;
        }
        return true;
    }

    private static boolean rawQuads(List<BakedQuad> quads, int color) {
        if (color != -1) return false;
        for (BakedQuad quad : quads) {
            if (!DefaultVertexFormats.ITEM.equals(quad.getFormat()) || quad.hasTintIndex()) return false;
        }
        return true;
    }

    private static void appendRaw(BufferBuilder buffer, List<BakedQuad> quads, ItemModelGeometry geometry) {
        if (geometry != null) geometry.markSpritesActive();
        for (BakedQuad quad : quads) {
            if (geometry == null) {
                final TextureAtlasSprite sprite = quad.getSprite();
                if (sprite != null) SpriteUtil.markSpriteActive(sprite);
            }
            buffer.addVertexData(quad.getVertexData());
        }
    }
}
