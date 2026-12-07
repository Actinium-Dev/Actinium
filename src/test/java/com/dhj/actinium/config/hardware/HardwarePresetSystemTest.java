package com.dhj.actinium.config.hardware;

import com.dhj.actinium.config.ActiniumModernConfig;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HardwarePresetSystemTest {
    @AfterEach
    void tearDown() {
        HardwareDiscoveryBridge.resetForTesting();
    }

    @Test
    void mergesBuiltinSystemPackAndUserSingleManifestById(@TempDir Path tempDir) throws Exception {
        Path configDir = tempDir.resolve("config");
        Path systemDir = tempDir.resolve("system");
        Files.createDirectories(configDir);
        Files.createDirectories(systemDir);

        Files.writeString(systemDir.resolve(ActiniumModernConfig.HARDWARE_FILE_NAME),
                "{\n"
                        + "  profiles: [\n"
                        + "    {\n"
                        + "      id: 'adreno-7xx',\n"
                        + "      priority: 50,\n"
                        + "      match: { vendor: 'qualcomm', rendererRegex: 'Adreno \\\\(TM\\\\) 7\\\\d\\\\d' },\n"
                        + "      options: { 'performance.chunk_builder_threads': 2, 'advanced.allow_direct_memory_access': false },\n"
                        + "    },\n"
                        + "  ],\n"
                        + "}\n", StandardCharsets.UTF_8);

        Files.writeString(configDir.resolve(ActiniumModernConfig.PACK_HARDWARE_FILE_NAME),
                "{\n"
                        + "  profiles: [\n"
                        + "    {\n"
                        + "      id: 'adreno-7xx',\n"
                        + "      options: { 'performance.chunk_builder_threads': 4 },\n"
                        + "    },\n"
                        + "  ],\n"
                        + "}\n", StandardCharsets.UTF_8);

        Files.writeString(configDir.resolve(ActiniumModernConfig.HARDWARE_FILE_NAME),
                "{\n"
                        + "  profiles: [\n"
                        + "    {\n"
                        + "      id: 'mobileglues-compat',\n"
                        + "      enabled: false,\n"
                        + "    },\n"
                        + "    {\n"
                        + "      id: 'adreno-7xx',\n"
                        + "      priority: 90,\n"
                        + "    },\n"
                        + "  ],\n"
                        + "}\n", StandardCharsets.UTF_8);

        HardwareProfileCatalog catalog = new HardwareProfileCatalogImpl();
        List<HardwareProfile> profiles = catalog.load(configDir, systemDir);

        HardwareSnapshot snapshot = HardwareSnapshot.builder()
                .osName("Linux")
                .pojavRenderer("opengles3")
                .backend("opengl")
                .glVendor("Qualcomm")
                .glRenderer("Adreno (TM) 740 / MobileGlues")
                .glVersion("4.0.0 MobileGlues")
                .mobileGlues(true)
                .build();

        ResolvedHardwarePreset preset = new HardwareProfileMatcherImpl().match(snapshot, profiles);
        assertEquals(List.of("adreno-7xx"), preset.matchedProfileIds());
        assertEquals(4, ((Number) preset.options().get("performance.chunk_builder_threads").value()).intValue());
        assertEquals(Boolean.FALSE, preset.options().get("advanced.allow_direct_memory_access").value());
    }

    @Test
    void respectsUserModifiedOptionsUnlessForcedAndPublishesQuirks(@TempDir Path tempDir) {
        Path emptyConfig = tempDir.resolve("config");
        Path emptySystem = tempDir.resolve("system");

        HardwareProfileCatalog catalog = new HardwareProfileCatalogImpl();
        List<HardwareProfile> profiles = catalog.load(emptyConfig, emptySystem);

        HardwareSnapshot intelSnapshot = HardwareSnapshot.builder()
                .osName("Windows 11")
                .osArch("amd64")
                .backend("opengl")
                .glVendor("Intel")
                .glRenderer("Intel(R) Iris(R) Xe Graphics")
                .glVersion("4.6.0 - Build 32.0.101.7092")
                .glMajor(4)
                .glMinor(6)
                .build();

        SodiumGameOptions options = SodiumGameOptions.defaults();
        options.advanced.reuseIndirectTerrainBuffers = true;

        ResolvedHardwarePreset preset = HardwarePresetBootstrap.initialize(
                options,
                () -> intelSnapshot,
                catalog,
                new HardwareProfileMatcherImpl(),
                new HardwareOptionApplicatorImpl());

        assertTrue(preset.matchedProfileIds().contains("intel-iris-xe-7092-indirect-buffer"));
        assertFalse(options.advanced.reuseIndirectTerrainBuffers);
        assertTrue(HardwareDiscoveryBridge.isQuirkEnabled(HardwareQuirk.INTEL_INDIRECT_TERRAIN_BUFFER_NO_REUSE, false));
        assertNull(preset.quirkOverride(HardwareQuirk.AMD_POP_ATTRIB_BLEND_RESYNC));
    }

    @Test
    void nonForcedPresetDoesNotOverrideUserModifiedOption(@TempDir Path tempDir) {
        Path emptyConfig = tempDir.resolve("config");
        Path emptySystem = tempDir.resolve("system");
        List<HardwareProfile> profiles = new HardwareProfileCatalogImpl().load(emptyConfig, emptySystem);

        HardwareSnapshot mobileGluesSnapshot = HardwareSnapshot.builder()
                .osFamily("android")
                .backend("opengl")
                .glVendor("Qualcomm")
                .glRenderer("MobileGlues")
                .glVersion("4.0.0")
                .mobileGlues(true)
                .build();

        SodiumGameOptions defaultOptions = SodiumGameOptions.defaults();
        ResolvedHardwarePreset preset = new HardwareProfileMatcherImpl().match(mobileGluesSnapshot, profiles);
        new HardwareOptionApplicatorImpl().apply(defaultOptions, preset);
        assertEquals(MultiDrawMode.DIRECT, defaultOptions.advanced.multiDrawMode);
        assertEquals(GpuCullingMode.CPU_ONLY, defaultOptions.performance.gpuCullingMode);

        SodiumGameOptions customizedOptions = SodiumGameOptions.defaults();
        customizedOptions.performance.gpuCullingMode = GpuCullingMode.CPU_ONLY;
        customizedOptions.advanced.multiDrawMode = MultiDrawMode.DIRECT;
        HardwareProfile softOverride = HardwareProfile.builder("custom-soft")
                .force(false)
                .match(HardwareMatchCriteria.builder().mobileGlues(true).build())
                .putOption("advanced.multi_draw_mode", "INDIRECT")
                .build();
        ResolvedHardwarePreset softPreset = new HardwareProfileMatcherImpl()
                .match(mobileGluesSnapshot, List.of(softOverride));
        new HardwareOptionApplicatorImpl().apply(customizedOptions, softPreset);
        assertEquals(MultiDrawMode.DIRECT, customizedOptions.advanced.multiDrawMode);
    }
}
