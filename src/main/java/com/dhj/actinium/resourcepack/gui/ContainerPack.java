package com.dhj.actinium.resourcepack.gui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Holds container rules in resource-pack precedence and filename order. */
final class ContainerPack {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/CustomGuis");
    private final Map<ContainerGui, List<ContainerRule>> rules;

    private ContainerPack(Map<ContainerGui, List<ContainerRule>> rules) {
        this.rules = rules;
    }

    static ContainerPack load(ResourcePackIndex index) {
        Map<ContainerGui, List<ContainerRule>> rules = new EnumMap<>(ContainerGui.class);
        for (ResourceLocation file : index.find(id -> id.getPath().startsWith("optifine/gui/container/")
                && id.getPath().endsWith(".properties"))) {
            try {
                ContainerRule rule = ContainerRule.parse(file, index.readProperties(file));
                for (ResourceLocation texture : rule.textures().values()) {
                    if (!index.exists(texture)) throw new IllegalArgumentException("Missing container texture " + texture);
                }
                rules.computeIfAbsent(rule.container(), ignored -> new ArrayList<>()).add(rule);
            } catch (IOException | IllegalArgumentException ex) {
                LOGGER.warn("Failed to load container GUI rule {} in {}", file, index.packName(file), ex);
            }
        }
        rules.replaceAll((ignored, values) -> List.copyOf(values));
        return new ContainerPack(Map.copyOf(rules));
    }

    boolean contains(ContainerGui container) {
        return rules.containsKey(container);
    }

    boolean usesCareer(ContainerGui container) {
        return rules.getOrDefault(container, List.of()).stream().anyMatch(ContainerRule::usesCareer);
    }

    ResourceLocation select(ResourceLocation original, ContainerSubject subject) {
        for (ContainerRule rule : rules.getOrDefault(subject.container(), List.of())) {
            if (rule.matches(subject)) return rule.textures().getOrDefault(original, original);
        }
        return original;
    }
}
