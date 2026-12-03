package com.gtnewhorizons.angelica.rendering.items;

import com.dhj.actinium.render.terrain.sprite.SpriteUtil;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

import java.util.Arrays;
import java.util.List;

/** Stores one stable model sample and its tint runs in their original rendering order. */
public final class ItemModelGeometry {
    private final List<BakedQuad>[] faces;
    private final List<BakedQuad> quads;
    private final Layer[] layers;
    private final TextureAtlasSprite[] sprites;
    private final boolean itemFormat;
    private final boolean simpleLit;
    private final boolean whiteColors;
    private final boolean tinted;
    private final int[] untintedColors;

    private ItemModelGeometry(List<BakedQuad>[] faces, List<BakedQuad> quads, Layer[] layers,
                              TextureAtlasSprite[] sprites, boolean itemFormat, boolean simpleLit, boolean whiteColors) {
        this.faces = faces;
        this.quads = quads;
        this.layers = layers;
        this.sprites = sprites;
        this.itemFormat = itemFormat;
        this.simpleLit = simpleLit;
        this.whiteColors = whiteColors;
        boolean tinted = false;
        for (Layer layer : layers) tinted |= layer.tintIndex != -1;
        this.tinted = tinted;
        untintedColors = new int[layers.length];
        Arrays.fill(untintedColors, -1);
    }

    /** Samples the directional and general quad lists once when a stable owner is first used. */
    @SuppressWarnings("unchecked")
    static ItemModelGeometry sample(IBakedModel model) {
        final List<BakedQuad>[] faces = new List[EnumFacing.VALUES.length + 1];
        final ObjectArrayList<BakedQuad> flattened = new ObjectArrayList<>();
        for (int i = 0; i < EnumFacing.VALUES.length; i++) {
            faces[i] = List.copyOf(model.getQuads(null, EnumFacing.VALUES[i], 0L));
            flattened.addAll(faces[i]);
        }
        faces[EnumFacing.VALUES.length] = List.copyOf(model.getQuads(null, null, 0L));
        flattened.addAll(faces[EnumFacing.VALUES.length]);
        final List<BakedQuad> quads = List.copyOf(flattened);
        boolean itemFormat = true;
        boolean simpleLit = true;
        boolean whiteColors = true;
        final ObjectArrayList<Layer> layers = new ObjectArrayList<>();
        final ReferenceOpenHashSet<TextureAtlasSprite> seenSprites = new ReferenceOpenHashSet<>();
        final ObjectArrayList<TextureAtlasSprite> sprites = new ObjectArrayList<>();
        int start = 0;
        for (int i = 0; i < quads.size(); i++) {
            final BakedQuad quad = quads.get(i);
            final TextureAtlasSprite sprite = quad.getSprite();
            if (sprite != null && seenSprites.add(sprite)) sprites.add(sprite);
            final boolean item = DefaultVertexFormats.ITEM.equals(quad.getFormat());
            itemFormat &= item;
            simpleLit &= quad.shouldApplyDiffuseLighting()
                && (item || !quad.getFormat().hasUvOffset(1));
            if (item && whiteColors) {
                final int colorOffset = quad.getFormat().getColorOffset() / Integer.BYTES;
                final int stride = quad.getFormat().getIntegerSize();
                final int[] data = quad.getVertexData();
                for (int vertex = 0; vertex < 4; vertex++) {
                    if (data[vertex * stride + colorOffset] != -1) {
                        whiteColors = false;
                        break;
                    }
                }
            }
            if (i > start && quad.getTintIndex() != quads.get(start).getTintIndex()) {
                layers.add(new Layer(quads.subList(start, i), quads.get(start).getTintIndex()));
                start = i;
            }
        }
        if (!quads.isEmpty()) layers.add(new Layer(quads.subList(start, quads.size()), quads.get(start).getTintIndex()));
        return new ItemModelGeometry(faces, quads, layers.toArray(Layer[]::new), sprites.toArray(TextureAtlasSprite[]::new),
            itemFormat, simpleLit, whiteColors);
    }

    /** Returns sampled directional lists in the same order as RenderItem. */
    public List<BakedQuad>[] faces() { return faces; }

    /** Returns the immutable flattened view used by the lit-item renderer. */
    public List<BakedQuad> quads() { return quads; }

    /** Returns the shared immutable sprite references used by retained item drawing resources. */
    public TextureAtlasSprite[] sprites() { return sprites; }

    /** Marks animated textures once per unique sprite when their cached model is submitted. */
    public void markSpritesActive() {
        for (TextureAtlasSprite sprite : sprites) SpriteUtil.markSpriteActive(sprite);
    }

    /** Returns contiguous tint runs, preserving transparent and overlapping quad order. */
    public Layer[] layers() { return layers; }

    /** Resolves one current auxiliary color per tint run; uncolored models reuse their immutable defaults. */
    public int[] layerColors(ItemColors colors, int color, ItemStack stack) {
        if (color == -1 && (!tinted || stack == null || stack.isEmpty())) return untintedColors;
        final int[] resolved = new int[layers.length];
        for (int i = 0; i < layers.length; i++) {
            resolved[i] = ItemTintColors.resolve(colors, layers[i].tintIndex, color, stack);
        }
        return resolved;
    }

    /** Whether the raw ITEM vertices already contain the complete color of an untinted draw. */
    public boolean rawUntinted() { return itemFormat && !tinted; }

    /** Whether every sampled quad has the exact ITEM vertex format. */
    public boolean itemFormat() { return itemFormat; }

    /** Whether the existing simple lit-item path accepts every sampled quad. */
    public boolean simpleLit() { return simpleLit; }

    /** Whether tint multiplication can be deferred without the source-color byte truncation. */
    public boolean whiteColors() { return itemFormat && whiteColors; }

    /** Describes one contiguous tint layer whose geometry is independent of the current stack. */
    public static final class Layer {
        private final List<BakedQuad> quads;
        private final int tintIndex;

        private Layer(List<BakedQuad> quads, int tintIndex) {
            this.quads = quads;
            this.tintIndex = tintIndex;
        }

        /** Returns quads in their original order within this run. */
        public List<BakedQuad> quads() { return quads; }

        /** Returns the dynamically resolved tint index, or -1 for an untinted run. */
        public int tintIndex() { return tintIndex; }
    }
}
