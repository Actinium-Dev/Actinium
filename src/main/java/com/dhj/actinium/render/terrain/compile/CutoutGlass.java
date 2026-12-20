package com.dhj.actinium.render.terrain.compile;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.BlockRenderLayer;
import org.jetbrains.annotations.Nullable;

import static net.minecraft.block.material.Material.GLASS;

/** Marks ordinary binary glass after render-pass optimization, without changing the mesh layout. */
public final class CutoutGlass {
    public static final String KEY = "actinium:cutout_glass";

    private CutoutGlass() { }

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
        // The shader clamps its sample to a 16-texel tile. Also accept aligned 2x2 CTM sheets.
        return aligned(sprite.getOriginX(), sprite.getOriginY(), sprite.getIconWidth(), sprite.getIconHeight())
                ? coverage : selected;
    }

    static boolean aligned(int x, int y, int width, int height) {
        return (width == 16 || width == 32) && height == width && ((x | y) & 15) == 0;
    }
}
