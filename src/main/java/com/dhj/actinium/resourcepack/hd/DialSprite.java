package com.dhj.actinium.resourcepack.hd;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.Collections;
import java.util.function.Function;

final class DialSprite extends TextureAtlasSprite {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");
    private final HdDial dial;
    private final double angle;

    DialSprite(String id, HdDial dial, double angle) {
        super(id);
        this.dial = dial;
        this.angle = angle;
    }

    @Override
    public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
        return true;
    }

    @Override
    public boolean load(IResourceManager manager, ResourceLocation location, Function<ResourceLocation, TextureAtlasSprite> getter) {
        try (var resource = manager.getResource(location)) {
            loadSprite(new PngSizeInfo(resource.getInputStream()), resource.getMetadata("animation") != null);
        } catch (IOException exception) {
            LOGGER.warn("Cannot load dial target {}", location, exception);
            return true;
        }
        setFramesTextureData(Collections.singletonList(new int[][]{dial.render(getIconWidth(), getIconHeight(), angle)}));
        return false;
    }
}
