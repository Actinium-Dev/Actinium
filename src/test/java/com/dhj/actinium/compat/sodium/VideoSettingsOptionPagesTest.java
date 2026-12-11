package com.dhj.actinium.compat.sodium;

import com.dhj.actinium.api.options.VideoSettings;
import dhj.embeddedt.embeddium.api.options.structure.Option;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class VideoSettingsOptionPagesTest {
    @Test
    void optionsShareModPageAndSaveCallbackRunsOnce() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String modId = "test_" + suffix;
        AtomicInteger saves = new AtomicInteger();
        AtomicBoolean firstValue = new AtomicBoolean();
        AtomicBoolean secondValue = new AtomicBoolean();
        Runnable save = saves::incrementAndGet;

        VideoSettings.booleanOption(modId, modId + ".first")
                .tooltip(modId + ".first.tooltip")
                .binding(firstValue::get, firstValue::set)
                .onSave(save)
                .register();
        VideoSettings.booleanOption(modId, modId + ".second")
                .tooltip(modId + ".second.tooltip")
                .binding(secondValue::get, secondValue::set)
                .onSave(save)
                .register();

        OptionPage page = VideoSettingsOptionPages.createPages().stream()
                .filter(candidate -> candidate.getId().getModId().equals(modId))
                .findFirst()
                .orElseThrow();

        assertEquals(2, page.getOptions().size());
        assertSame(page.getOptions().getFirst().getStorage(), page.getOptions().getLast().getStorage());
        Option<Boolean> firstOption = asBooleanOption(page.getOptions().getFirst());
        firstOption.setValue(true);
        firstOption.applyChanges();
        assertEquals(true, firstValue.get());
        firstOption.getStorage().save();
        assertEquals(1, saves.get());
        assertEquals(modId, page.getId().getModId());
    }

    @SuppressWarnings("unchecked")
    private static Option<Boolean> asBooleanOption(Option<?> option) {
        return (Option<Boolean>) option;
    }
}
