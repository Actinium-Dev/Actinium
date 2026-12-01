package com.dhj.actinium.resourcepack.gui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackIndex.PackResource;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Holds container rules in resource-pack precedence and filename order. */
final class ContainerPack {
    static final Logger LOGGER = LogManager.getLogger("Actinium/CustomGuis");
    private final Map<ContainerGui, List<ContainerRule>> rules;

    private ContainerPack(Map<ContainerGui, List<ContainerRule>> rules) {
        this.rules = rules;
    }

    static ContainerPack load(ResourcePackIndex index) {
        Map<ContainerGui, List<ContainerRule>> rules = new EnumMap<>(ContainerGui.class);
        List<PackResource> files = new ArrayList<>();
        for (ResourceLocation file : index.find(id -> id.getPath().startsWith("optifine/gui/container/")
                && id.getPath().endsWith(".properties"))) {
            files.addAll(index.copies(file));
        }
        files.sort(Comparator.comparingInt(PackResource::priority).reversed().thenComparing(copy -> copy.id().toString()));
        for (PackResource copy : files) {
            try {
                ContainerRule rule = ContainerRule.parse(copy.id(), copy.readProperties());
                rules.computeIfAbsent(rule.container(), ignored -> new ArrayList<>()).add(rule);
            } catch (IOException | IllegalArgumentException ex) {
                LOGGER.warn("Failed to load container GUI rule {} in {}", copy.id(), copy.pack().getPackName(), ex);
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
