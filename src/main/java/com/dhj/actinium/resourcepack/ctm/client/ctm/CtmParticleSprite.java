package com.dhj.actinium.resourcepack.ctm.client.ctm;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Samples particle UVs from one CTM output tile of an already stitched sprite. */
final class CtmParticleSprite extends TextureAtlasSprite {
    private final TextureAtlasSprite atlas;
    private final CtmSubmap tile;

    CtmParticleSprite(TextureAtlasSprite atlas, CtmSubmap tile) {
        super(atlas.getIconName());
        this.atlas = atlas;
        this.tile = tile;
        setIconWidth((int) (atlas.getIconWidth() * tile.width / 16));
        setIconHeight((int) (atlas.getIconHeight() * tile.height / 16));
    }

    @Override public float getMinU() { return getInterpolatedU(0); }
    @Override public float getMaxU() { return getInterpolatedU(16); }
    @Override public float getMinV() { return getInterpolatedV(0); }
    @Override public float getMaxV() { return getInterpolatedV(16); }

    @Override public float getInterpolatedU(double u) { return atlas.getInterpolatedU(tile.xOffset + u * tile.width / 16); }
    @Override public float getInterpolatedV(double v) { return atlas.getInterpolatedV(tile.yOffset + v * tile.height / 16); }
    @Override public float getUnInterpolatedU(float u) { return (atlas.getUnInterpolatedU(u) - tile.xOffset) * 16 / tile.width; }
    @Override public float getUnInterpolatedV(float v) { return (atlas.getUnInterpolatedV(v) - tile.yOffset) * 16 / tile.height; }
}
