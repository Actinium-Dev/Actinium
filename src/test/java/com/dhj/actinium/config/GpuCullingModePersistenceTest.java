package com.dhj.actinium.config;

import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GpuCullingModePersistenceTest {
    private static final String CONFIG_NAME = "actinium-options-gpu-culling-test.toml";
    private static final Path CONFIG_PATH = Path.of("config", CONFIG_NAME);

    @BeforeEach
    @AfterEach
    void deleteTestConfig() throws IOException {
        Files.deleteIfExists(CONFIG_PATH);
    }

    @Test
    void selectedModeSurvivesASaveAndReload() throws IOException {
        SodiumGameOptions options = SodiumGameOptions.load(CONFIG_NAME);
        options.performance.gpuCullingMode = GpuCullingMode.CPU_ONLY;

        SodiumGameOptions.writeToDisk(options);

        assertEquals(GpuCullingMode.CPU_ONLY, SodiumGameOptions.load(CONFIG_NAME).performance.gpuCullingMode);
    }
}
