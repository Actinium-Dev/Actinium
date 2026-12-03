package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.LegacyTextureResources;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackIndex.PackResource;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

/** Resolves each independent animation against the active resource stack. */
record HdTextureAnimation(ResourceLocation target, HdAnimation frames) {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");
    private static final Pattern ANIMATION_FILE = Pattern.compile("(?:optifine|mcpatcher)/anim/.+\\.properties");

    static List<HdTextureAnimation> load(ResourcePackIndex index) {
        Comparator<PackResource> precedence = Comparator.comparingInt(PackResource::priority)
                .thenComparing(copy -> copy.id().getPath().startsWith("optifine/"))
                .thenComparing(copy -> copy.id().toString());
        var configurations = new ArrayList<PackResource>();
        for (var id : index.find(path -> ANIMATION_FILE.matcher(path.getPath()).matches())) {
            var copies = index.copies(id);
            if (id.getPath().startsWith("optifine/")) configurations.addAll(copies);
            else if (!copies.isEmpty()) configurations.add(copies.getFirst());
        }
        configurations.sort(precedence.reversed());
        List<HdTextureAnimation> animations = new ArrayList<>();
        for (PackResource copy : configurations) {
            ResourceLocation file = copy.id();
            try {
                Properties properties = copy.readProperties();
                ResourceLocation target = LegacyTextureResources.path(index, file, properties.getProperty("to"));
                int targetPriority = index.priority(target);
                if (targetPriority < 0) throw new IOException("Missing animation target " + target);
                if (targetPriority > copy.priority()) continue;
                if (file.getPath().startsWith("optifine/") && targetPriority < copy.priority()) continue;
                ResourceLocation source = LegacyTextureResources.path(index, file, properties.getProperty("from"));
                HdAnimation frames = HdAnimation.parse(file, properties, LegacyTextureResources.image(index, source), LegacyTextureResources.image(index, target));
                if (animations.stream().noneMatch(animation -> animation.target.equals(target) && animation.frames.overlaps(frames))) {
                    animations.add(new HdTextureAnimation(target, frames));
                }
            } catch (IOException | IllegalArgumentException exception) {
                LOGGER.warn("Skipping animation {} from {}: {}", file, copy.pack().getPackName(), exception.getMessage());
            }
        }
        return List.copyOf(animations);
    }
}
