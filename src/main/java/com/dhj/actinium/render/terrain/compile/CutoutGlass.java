package com.dhj.actinium.render.terrain.compile;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.BlockRenderLayer;
import org.jetbrains.annotations.Nullable;

import static net.minecraft.block.material.Material.GLASS;

/** Selects tile-local coverage for binary glass and emissive masks without changing the mesh layout. */
public final class CutoutGlass {
    public static final String KEY = "actinium:cutout_glass";
    public static final String BLOOM_KEY = "actinium:bloom_coverage";
    public static final String BLOOM_CUTOUT_KEY = "actinium:bloom_cutout";

    private CutoutGlass() { }

    /** Complementary shell and light masks must agree on the sampled texel, even at grazing angles. */
    public static Material bloomMask(RenderPassConfiguration<?> config, Material selected,
                                     @Nullable TextureAtlasSprite sprite) {
        Material mask = config.namedMaterials().get(BLOOM_CUTOUT_KEY);
        if (mask != null && mask.pass == selected.pass && selected.mipped && sprite != null
                && SpriteTransparencyLevel.Holder.getTransparencyLevel(sprite) == SpriteTransparencyLevel.TRANSPARENT) {
            return mask;
        }
        return selected;
    }

    /** Only fully aligned, binary masks can use tile-local taps. Animated frames share this classification. */
    public static Material selectBloom(RenderPassConfiguration<?> config, Material selected,
                                       @Nullable TextureAtlasSprite sprite) {
        Material bloom = config.namedMaterials().get(BLOOM_KEY);
        if (bloom == null || selected.pass != bloom.pass || !selected.mipped || sprite == null
                || sprite.getIconWidth() != 16 || sprite.getIconHeight() != 16
                || ((sprite.getOriginX() | sprite.getOriginY()) & 15) != 0
                || SpriteTransparencyLevel.Holder.getTransparencyLevel(sprite) != SpriteTransparencyLevel.TRANSPARENT) {
            return selected;
        }
        return bloom;
    }

    public static boolean eligibleBlock(BlockRenderLayer layer, IBlockState state) {
        return layer == BlockRenderLayer.CUTOUT && state.getMaterial() == GLASS;
    }

    public static Material select(RenderPassConfiguration<?> config, Material selected,
                                  @Nullable TextureAtlasSprite sprite) {
        Material coverage = config.namedMaterials().get(KEY);
        if (coverage == null || selected != config.getMaterialForRenderType(BlockRenderLayer.CUTOUT)
                || sprite == null || sprite.hasAnimationMetadata()
                || SpriteTransparencyLevel.Holder.getTransparencyLevel(sprite) != SpriteTransparencyLevel.TRANSPARENT) {
            return selected;
        }
        // The shader clamps its taps to a 16-texel tile. Also accept aligned 2x2 CTM sheets.
        return aligned(sprite.getOriginX(), sprite.getOriginY(), sprite.getIconWidth(), sprite.getIconHeight())
                ? coverage : selected;
    }

    static boolean aligned(int x, int y, int width, int height) {
        return (width == 16 || width == 32) && height == width && ((x | y) & 15) == 0;
    }
}
