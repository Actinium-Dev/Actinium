package com.dhj.actinium.resourcepack.item;

import java.util.Map;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Supplies an atlas pair to terrain tests without stitching a live atlas. */
public final class EmissiveTestSupport {
    private EmissiveTestSupport() {}

    public static AtlasEmissive pair(TextureAtlasSprite base, TextureAtlasSprite glow) {
        return new AtlasEmissive(Map.of(base, glow));
    }
}
