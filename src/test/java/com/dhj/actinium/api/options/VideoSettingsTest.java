package com.dhj.actinium.api.options;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoSettingsTest {
    @Test
    void registersBindingAndRejectsDuplicateKeys() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String modId = "test_" + suffix;
        String nameKey = modId + ".options.enabled";
        AtomicBoolean value = new AtomicBoolean();

        BooleanOption option = VideoSettings.booleanOption(modId, nameKey)
                .tooltip(nameKey + ".tooltip")
                .binding(value::get, value::set)
                .register();

        assertEquals(modId, option.getModId());
        assertEquals(nameKey, option.getNameKey());
        assertTrue(VideoSettings.booleanOptions().contains(option));
        option.setValue(true);
        assertTrue(option.getValue());

        assertThrows(IllegalStateException.class, () -> VideoSettings.booleanOption(modId, nameKey)
                .tooltip(nameKey + ".tooltip")
                .binding(value::get, value::set)
                .register());
    }
}
