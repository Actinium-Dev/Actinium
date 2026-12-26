package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Session;
import org.lwjgl.opengl.GL11;

import java.net.Proxy;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.function.Supplier;

/** Binds a test-owned texture when an entity batch replays its render layer. */
public final class EntityTextureFixture {
    private EntityTextureFixture() {}

    public static SimpleReloadableResourceManager install(Path directory, int width, int height,
                                                          ResourceLocation texture, Supplier<ITextureObject> loaded) {
        return install(directory, width, height, location -> texture.equals(location) ? loaded.get() : null);
    }

    /** Resolves each layer's texture independently when a scene mixes models and entity effects. */
    public static SimpleReloadableResourceManager install(Path directory, int width, int height,
                                                          Function<ResourceLocation, ITextureObject> loaded) {
        final var folder = directory.toFile();
        final var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        final TextureManager textures = new TextureManager(resources) {
            @Override
            public ITextureObject getTexture(ResourceLocation location) {
                return loaded.apply(location);
            }

            @Override
            public void bindTexture(ResourceLocation location) {
                final int id = getTexture(location).getGlTextureId();
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, id);
                ModelPartBatcher.onTextureBind(location, id);
            }
        };
        final var client = new Minecraft(new GameConfiguration(
            new GameConfiguration.UserInformation(new Session("EntityTest", "0", "", "legacy"),
                new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
            new GameConfiguration.DisplayInformation(width, height, false, false),
            new GameConfiguration.FolderInformation(folder, folder, folder, null),
            new GameConfiguration.GameInformation(false, "1.12.2", "release"),
            new GameConfiguration.ServerInformation(null, 0))) {
            @Override
            public TextureManager getTextureManager() {
                return textures;
            }

            @Override
            public IResourceManager getResourceManager() {
                return resources;
            }
        };
        client.gameSettings = new GameSettings();
        return resources;
    }
}
