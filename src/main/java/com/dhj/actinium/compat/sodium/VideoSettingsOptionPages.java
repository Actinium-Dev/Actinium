package com.dhj.actinium.compat.sodium;

import com.dhj.actinium.api.options.BooleanOption;
import com.dhj.actinium.api.options.VideoSettings;
import dhj.embeddedt.embeddium.api.options.OptionIdentifier;
import dhj.embeddedt.embeddium.api.options.control.TickBoxControl;
import dhj.embeddedt.embeddium.api.options.structure.OptionGroup;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpl;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.OptionStorage;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Converts registered boolean settings to pages consumed by Actinium's existing option host. */
final class VideoSettingsOptionPages {
    private VideoSettingsOptionPages() {
    }

    static List<OptionPage> createPages() {
        Map<String, List<BooleanOption>> optionsByMod = new LinkedHashMap<>();
        for (BooleanOption option : VideoSettings.booleanOptions()) {
            optionsByMod.computeIfAbsent(option.getModId(), ignored -> new ArrayList<>()).add(option);
        }

        List<OptionPage> pages = new ArrayList<>(optionsByMod.size());
        for (Map.Entry<String, List<BooleanOption>> entry : optionsByMod.entrySet()) {
            pages.add(createPage(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(pages);
    }

    private static OptionPage createPage(String modId, List<BooleanOption> options) {
        Set<Runnable> saveCallbacks = new LinkedHashSet<>();
        OptionStorage<Void> storage = new OptionStorage<>() {
            @Override
            public Void getData() {
                return null;
            }

            @Override
            public void save() {
                saveCallbacks.forEach(Runnable::run);
            }
        };

        OptionGroup.Builder group = OptionGroup.createBuilder();
        for (BooleanOption option : options) {
            saveCallbacks.add(option.getSave());
            group.add(OptionImpl.createBuilder(boolean.class, storage)
                    .setId(OptionIdentifier.create(modId, option.getNameKey(), boolean.class))
                    .setName(TextComponent.translatable(option.getNameKey()))
                    .setTooltip(TextComponent.translatable(option.getTooltipKey()))
                    .setControl(TickBoxControl::new)
                    .setBinding((data, value) -> option.setValue(value), data -> option.getValue())
                    .build());
        }

        return new OptionPage(
                OptionIdentifier.create(modId, "actinium_video_settings"),
                TextComponent.translatable("options.videoTitle"),
                List.of(group.build()));
    }
}
