package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

/** Resolves each independent animation against the active resource stack. */
record HdTextureAnimation(ResourceLocation target, HdAnimation frames) {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");

    static List<HdTextureAnimation> load(ResourcePackIndex index) {
        Comparator<ResourceLocation> precedence = Comparator.<ResourceLocation>comparingInt(index::priority)
                .thenComparing(id -> id.getPath().startsWith("optifine/"))
                .thenComparing(ResourceLocation::toString);
        var configurations = new ArrayList<>(index.find(id -> id.getPath().matches("(?:optifine|mcpatcher)/anim/.+\\.properties")));
        configurations.sort(precedence.reversed());
        List<HdTextureAnimation> animations = new ArrayList<>();
        for (ResourceLocation file : configurations) {
            try {
                Properties properties = index.readProperties(file);
                ResourceLocation target = path(index, file, properties.getProperty("to"));
                if (index.priority(target) > index.priority(file)) continue;
                ResourceLocation source = path(index, file, properties.getProperty("from"));
                HdAnimation frames = HdAnimation.parse(properties, image(index, source), image(index, target));
                if (animations.stream().noneMatch(animation -> animation.target.equals(target) && animation.frames.overlaps(frames))) {
                    animations.add(new HdTextureAnimation(target, frames));
                }
            } catch (IOException | IllegalArgumentException exception) {
                LOGGER.warn("Skipping animation {} from {}: {}", file, index.packName(file), exception.getMessage());
            }
        }
        return List.copyOf(animations);
    }

    private static ResourceLocation path(ResourcePackIndex index, ResourceLocation config, String path) {
        if (path == null || path.isBlank()) throw new IllegalArgumentException("Missing animation texture path");
        String value = path.trim();
        if (value.startsWith("assets/minecraft/")) return new ResourceLocation("minecraft", value.substring(17));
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

    private static BufferedImage image(ResourcePackIndex index, ResourceLocation location) throws IOException {
        try (var input = index.open(location)) {
            BufferedImage image = ImageIO.read(input);
            if (image == null) throw new IOException("Invalid animation PNG " + location);
            return image;
        }
    }
}
