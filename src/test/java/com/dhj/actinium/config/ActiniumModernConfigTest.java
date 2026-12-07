package com.dhj.actinium.config;

import cc.sirrus.modernconfig.api.ConfigLayer;
import cc.sirrus.modernconfig.api.MixinConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiniumModernConfigTest {
    @Test
    void resolvesUnifiedHardwareProfilePathsAcrossLayers(@TempDir Path tempDir) {
        Path configDir = tempDir.resolve("config");
        Path systemDir = tempDir.resolve("system");

        assertEquals(systemDir.resolve(ActiniumModernConfig.HARDWARE_FILE_NAME),
                ActiniumModernConfig.resolveHardwareProfilePath(ConfigLayer.SYSTEM, configDir, systemDir));
        assertEquals(configDir.resolve(ActiniumModernConfig.PACK_HARDWARE_FILE_NAME),
                ActiniumModernConfig.resolveHardwareProfilePath(ConfigLayer.PACK, configDir, systemDir));
        assertEquals(configDir.resolve(ActiniumModernConfig.HARDWARE_FILE_NAME),
                ActiniumModernConfig.resolveHardwareProfilePath(ConfigLayer.USER, configDir, systemDir));
    }

    @Test
    void mixinConfigPersistsActiniumEarlySwitches(@TempDir Path tempDir) throws Exception {
        Path path = tempDir.resolve("actinium-mixins.toml");
        try (MixinConfig mc = ActiniumModernConfig.mixinConfig(path)) {
            assertTrue(mc.enabled("com.dhj.actinium.mixin.core.terrain.BufferBuilderMixin"));
            assertTrue(mc.isEnabled("com.dhj.actinium.mixin.core.terrain.BufferBuilderMixin"));
        }
        String content = Files.readString(path, StandardCharsets.UTF_8);
        assertTrue(content.contains("BufferBuilderMixin = true"));
    }
}
