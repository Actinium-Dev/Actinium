package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.LegacyTextureResources;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
                ResourceLocation target = LegacyTextureResources.path(index, file, properties.getProperty("to"));
                if (index.priority(target) > index.priority(file)) continue;
                ResourceLocation source = LegacyTextureResources.path(index, file, properties.getProperty("from"));
                HdAnimation frames = HdAnimation.parse(file, properties, LegacyTextureResources.image(index, source), LegacyTextureResources.image(index, target));
                if (animations.stream().noneMatch(animation -> animation.target.equals(target) && animation.frames.overlaps(frames))) {
                    animations.add(new HdTextureAnimation(target, frames));
                }
            } catch (IOException | IllegalArgumentException exception) {
                LOGGER.warn("Skipping animation {} from {}: {}", file, index.packName(file), exception.getMessage());
            }
        }
        return List.copyOf(animations);
    }
}
