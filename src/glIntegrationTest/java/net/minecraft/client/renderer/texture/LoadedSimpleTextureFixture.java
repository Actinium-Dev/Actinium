package net.minecraft.client.renderer.texture;

import net.minecraft.util.ResourceLocation;

/** Seeds an already loaded texture without initializing Minecraft's missing-texture uploader. */
public final class LoadedSimpleTextureFixture {
    private LoadedSimpleTextureFixture() {}

    /** Uses the texture package's protected access to attach the native fixture's initialized image. */
    public static SimpleTexture create(ResourceLocation location, int textureId) {
        final SimpleTexture texture = new SimpleTexture(location);
        texture.glTextureId = textureId;
        return texture;
    }
}
