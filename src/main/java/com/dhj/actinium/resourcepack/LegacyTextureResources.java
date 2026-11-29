package com.dhj.actinium.resourcepack;

import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;

/** Resolves the legacy texture paths shared by HD animations, dials and skies. */
public final class LegacyTextureResources {
    private LegacyTextureResources() {}

    /** Resolves a texture relative to its configuration and the active resource namespace. */
    public static ResourceLocation path(ResourcePackIndex index, ResourceLocation config, String path) {
        if (path == null || path.isBlank()) throw new IllegalArgumentException("Missing texture path");
        String value = path.trim();
        if (value.startsWith("%blur%")) value = value.substring(6);
        if (value.startsWith("%clamp%")) value = value.substring(7);
        if (value.startsWith("assets/minecraft/")) return new ResourceLocation("minecraft", value.substring("assets/minecraft/".length()));
        if (value.contains(":")) return new ResourceLocation(value);
        String root = config.getPath().startsWith("optifine/") ? "optifine/" : "mcpatcher/";
        if (value.startsWith("/~")) value = value.substring(1);
        if (value.startsWith("~/")) {
            value = root + value.substring(2);
        } else if (value.startsWith("./") || !value.contains("/")) {
            value = config.getPath().substring(0, config.getPath().lastIndexOf('/') + 1)
                    + (value.startsWith("./") ? value.substring(2) : value);
        } else if (value.startsWith("/")) {
            value = value.substring(1);
            ResourceLocation absolute = new ResourceLocation(config.getNamespace(), value);
            // MCPatcher uses namespace-root paths, while OptiFine G5 also accepts its own directory root.
            if (!index.exists(absolute)) value = root + value;
        }
        return new ResourceLocation(config.getNamespace(), value);
    }

    /** Reads one selected PNG while closing the resource stream. */
    public static BufferedImage image(ResourcePackIndex index, ResourceLocation location) throws IOException {
        try (var input = index.open(location)) {
            BufferedImage image = ImageIO.read(input);
            if (image == null) throw new IOException("Invalid PNG " + location);
            return image;
        }
    }
}
