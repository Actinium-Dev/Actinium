package dhj.embeddedt.embeddium.impl.gui;

import com.electronwill.nightconfig.core.UnmodifiableCommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions.Choice;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.MacVulkanDriverChoice;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.texture.TexelSampling;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SodiumGameOptionsSerializationTest {
    private Path testConfigDirectory;
    private Path testConfigPath;
    private String testConfigName;

    @BeforeEach
    void createTestConfig() throws IOException {
        Path configDirectory = Path.of("config");
        Files.createDirectories(configDirectory);
        testConfigDirectory = Files.createTempDirectory(configDirectory, "options-serialization-");
        selectConfig("options.json");
    }

    private void selectConfig(String fileName) {
        testConfigPath = testConfigDirectory.resolve(fileName);
        testConfigName = Path.of("config").relativize(testConfigPath).toString();
    }

    @AfterEach
    void deleteTestConfig() throws IOException {
        try (var files = Files.newDirectoryStream(testConfigDirectory)) {
            for (Path file : files) {
                Files.delete(file);
            }
        }
        Files.delete(testConfigDirectory);
    }

    @Test
    void generatedTomlDocumentsEachOptionOnceAcrossSaves() throws IOException {
        selectConfig("actinium-options.toml");
        SodiumGameOptions.load(testConfigName);
        var generated = new TomlParser().parse(Files.readString(testConfigPath));
        assertOptionComments(generated);

        SodiumGameOptions.load(testConfigName).save();
        var saved = new TomlParser().parse(Files.readString(testConfigPath));
        assertEquals(generated.getComment("quality.circular_fog"), saved.getComment("quality.circular_fog"));
    }

    private static void assertOptionComments(UnmodifiableCommentedConfig config) {
        for (var entry : config.entrySet()) {
            if (entry.getValue() instanceof UnmodifiableCommentedConfig section) {
                assertOptionComments(section);
            } else {
                assertNotNull(entry.getComment(), entry.getKey());
                assertFalse(entry.getComment().isBlank(), entry.getKey());
            }
        }
    }

    @Test
    void importsOnlyStartupSettingsFromJson5WhenMigratingActiniumJson() throws IOException {
        selectConfig("actinium-options.toml");
        Path embeddium = testConfigDirectory.resolve("embeddium-options.json");
        Path json = testConfigDirectory.resolve("actinium-options.json");
        Path json5 = testConfigDirectory.resolve("actinium-options.json5");
        byte[] older = """
                {"advanced":{"gl_version":33}}
                """.getBytes(StandardCharsets.UTF_8);
        byte[] base = """
                {"advanced":{"gl_version":45,"multi_draw_mode":"DIRECT"},
                 "debug":{"render_doc":true,"enable_lwjgl_debug":true}}
                """.getBytes(StandardCharsets.UTF_8);
        byte[] overrides = """
                {
                  // Legacy boot settings
                  advanced: { gl_version: 33, multi_draw_mode: 'INDIRECT', },
                  debug: { enable_lwjgl_debug: false, render_doc_path: 'D:/renderdoc.dll', },
                }
                """.getBytes(StandardCharsets.UTF_8);
        Files.write(embeddium, older);
        Files.write(json, base);
        Files.write(json5, overrides);

        SodiumGameOptions migrated = SodiumGameOptions.load(testConfigName);
        assertEquals(45, migrated.advanced.glVersion);
        assertEquals(MultiDrawMode.DIRECT, migrated.advanced.multiDrawMode);
        assertFalse(migrated.debug.enableLwjglDebug);
        assertTrue(migrated.debug.renderDoc);
        assertEquals("D:/renderdoc.dll", migrated.debug.renderDocPath);
        assertTrue(Files.isRegularFile(testConfigPath));

        SodiumGameOptions saved = SodiumGameOptions.load(testConfigName);
        assertEquals(45, saved.advanced.glVersion);
        assertEquals(MultiDrawMode.DIRECT, saved.advanced.multiDrawMode);
        saved.debug.enableLwjglDebug = true;
        saved.advanced.glVersion = 46;
        saved.advanced.multiDrawMode = MultiDrawMode.INDIVIDUAL;
        saved.save();
        SodiumGameOptions reloaded = SodiumGameOptions.load(testConfigName);
        assertEquals(46, reloaded.advanced.glVersion);
        assertEquals(MultiDrawMode.INDIVIDUAL, reloaded.advanced.multiDrawMode);
        assertTrue(reloaded.debug.enableLwjglDebug);
        assertArrayEquals(older, Files.readAllBytes(embeddium));
        assertArrayEquals(base, Files.readAllBytes(json));
        assertArrayEquals(overrides, Files.readAllBytes(json5));
    }

    @Test
    void importsEmbeddiumWhenActiniumJsonIsMissing() throws IOException {
        selectConfig("actinium-options.toml");
        Path legacy = testConfigDirectory.resolve("embeddium-options.json");
        Files.writeString(legacy, """
                {"performance":{"use_translucent_face_sorting":false}}
                """);

        assertEquals(TranslucencyMode.OFF, SodiumGameOptions.load(testConfigName).performance.translucencyMode);
        assertOptionComments(new TomlParser().parse(Files.readString(testConfigPath)));
        Files.delete(legacy);
        assertEquals(TranslucencyMode.OFF, SodiumGameOptions.load(testConfigName).performance.translucencyMode);
    }

    @Test
    void migratesIndicatorRowsAroundNullEntries() throws IOException {
        selectConfig("actinium-options.toml");
        Files.writeString(testConfigDirectory.resolve("actinium-options.json"), """
                {"performance_indicator":{"rows":["memory",null,"fps"]}}
                """);

        assertFalse(SodiumGameOptions.load(testConfigName).isReadOnly());
        assertEquals(List.of("memory", "fps"), SodiumGameOptions.load(testConfigName).performanceIndicator.rows);
    }

    @Test
    void tomlRoundTripsTypedOptionsAndClearedWindowMode() throws IOException {
        selectConfig("actinium-options.toml");
        Files.writeString(testConfigPath, """
                [window]
                fullscreen_mode = "BORDERLESS"
                prefer_mailbox = true
                [quality]
                # Local preference
                circular_fog = false
                custom_key = "keep"
                custom_date = 2026-01-04
                """);
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals("BORDERLESS", options.window.fullscreenMode);
        assertNull(options.window.lastFullscreenMode);
        options.window.lastFullscreenMode = options.window.fullscreenMode;
        options.window.fullscreenMode = null;
        options.performance.translucencyMode = TranslucencyMode.FANCY;
        options.quality.biomeColorNoiseGrassIntensity = 0.125F;
        options.performanceIndicator.rows = List.of("gpu", "fps");
        options.debug.renderDocPath = "D:\\tools\\Render Doc\\renderdoc.dll";
        options.save();

        var saved = new TomlParser().parse(Files.readString(testConfigPath));
        assertEquals("Local preference", saved.getComment("quality.circular_fog").trim());
        assertNotNull(saved.getComment("window.prefer_mailbox"));
        assertNotNull(saved.getComment("window.last_fullscreen_mode"));
        assertEquals("keep", saved.get("quality.custom_key"));
        assertEquals(LocalDate.of(2026, 1, 4), saved.get("quality.custom_date"));
        SodiumGameOptions reloaded = SodiumGameOptions.load(testConfigName);
        assertNull(reloaded.window.fullscreenMode);
        assertEquals("BORDERLESS", reloaded.window.lastFullscreenMode);
        assertEquals(TranslucencyMode.FANCY, reloaded.performance.translucencyMode);
        assertEquals(0.125F, reloaded.quality.biomeColorNoiseGrassIntensity);
        assertEquals(List.of("gpu", "fps"), reloaded.performanceIndicator.rows);
        assertEquals(options.debug.renderDocPath, reloaded.debug.renderDocPath);
    }

    @Test
    void malformedTomlStaysReadOnlyUntilRepairedAndReloaded() throws IOException {
        selectConfig("actinium-options.toml");
        Files.writeString(testConfigDirectory.resolve("actinium-options.json"), """
                {"advanced":{"gl_version":33}}
                """);
        byte[] broken = "[advanced]\r\ngl_version = ".getBytes(StandardCharsets.UTF_8);
        Files.write(testConfigPath, broken);

        SodiumGameOptions fallback = SodiumGameOptions.load(testConfigName);
        assertTrue(fallback.isReadOnly());
        assertEquals(SodiumGameOptions.defaults().advanced.glVersion, fallback.advanced.glVersion);
        assertThrows(IllegalStateException.class, fallback::save);
        assertThrows(IllegalStateException.class, () -> SodiumGameOptions.writeToDisk(fallback));
        assertArrayEquals(broken, Files.readAllBytes(testConfigPath));

        Files.writeString(testConfigPath, "[advanced]\ngl_version = 45\n");
        SodiumGameOptions repaired = SodiumGameOptions.load(testConfigName);
        assertFalse(repaired.isReadOnly());
        assertEquals(45, repaired.advanced.glVersion);
        repaired.advanced.glVersion = 46;
        repaired.save();
        assertEquals(46, SodiumGameOptions.load(testConfigName).advanced.glVersion);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {}                               | AUTO
            {"multi_draw_mode":null}         | AUTO
            {"multi_draw_mode":"AUTO"}       | AUTO
            {"multi_draw_mode":"DIRECT"}     | DIRECT
            {"multi_draw_mode":"INDIRECT"}   | INDIRECT
            {"multi_draw_mode":"INDIVIDUAL"} | INDIVIDUAL
            """)
    void retainsSavedDrawModeAndDefaultsMissingModeToAuto(String advancedJson, MultiDrawMode expected) throws IOException {
        Files.writeString(testConfigPath, "{\"advanced\":" + advancedJson + "}");

        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(expected, options.advanced.multiDrawMode);
        options.save();
        assertEquals(expected, SodiumGameOptions.load(testConfigName).advanced.multiDrawMode);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {} | FAST
            {"use_translucent_face_sorting":false} | OFF
            {"use_translucent_face_sorting":true} | FAST
            {"use_translucent_face_sorting_v2":false} | OFF
            {"use_translucent_face_sorting":false,"use_translucent_face_sorting_v2":true} | FAST
            {"translucency_mode":"FANCY","use_translucent_face_sorting":false} | FANCY
            {"translucency_mode":"OFF","use_translucent_face_sorting_v2":true} | OFF
            {"translucency_mode":"FAST","use_translucent_face_sorting_v2":false} | FAST
            {"translucency_mode":null,"use_translucent_face_sorting":false} | FAST
            {"translucency_mode":"UNKNOWN","use_translucent_face_sorting":false} | FAST
            """)
    void migratesTranslucencyModeAndRewritesConfig(String performanceJson, TranslucencyMode expected) throws IOException {
        Files.writeString(testConfigPath, "{\"performance\":" + performanceJson + "}");

        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(expected, options.performance.translucencyMode);

        JsonObject savedPerformance = JsonParser.parseString(Files.readString(testConfigPath))
                .getAsJsonObject().getAsJsonObject("performance");
        assertEquals(expected.name(), savedPerformance.get("translucency_mode").getAsString());
        assertFalse(savedPerformance.has("use_translucent_face_sorting"));
        assertFalse(savedPerformance.has("use_translucent_face_sorting_v2"));
        assertEquals(expected, SodiumGameOptions.load(testConfigName).performance.translucencyMode);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {} | NEAREST
            {"use_rgss_texture_filtering":true} | LINEAR
            {"use_rgss_texture_filtering":true,"texel_sampling":"NEAREST"} | NEAREST
            {"texel_sampling":"LINEAR"} | LINEAR
            {"texel_sampling":"UNKNOWN"} | NEAREST
            """)
    void migratesAtlasFilteringOnceAndKeepsItIndependentOfRgss(String qualityJson, TexelSampling expected) throws IOException {
        Files.writeString(testConfigPath, "{\"quality\":" + qualityJson + "}");
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(expected, options.quality.texelSampling);
        options.quality.useRgssTextureFiltering = !options.quality.useRgssTextureFiltering;
        options.save();
        assertEquals(expected, SodiumGameOptions.load(testConfigName).quality.texelSampling);
    }

    @Test
    void debugFlagsSurviveASaveAndReload() {
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        options.debug.disableErrorChecks = true;
        options.save();

        SodiumGameOptions reloaded = SodiumGameOptions.load(testConfigName);
        assertTrue(reloaded.debug.disableErrorChecks);
    }

    @Test
    void manualCaptureSelectionsSurviveSaveAndReload() {
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        options.debug.sceneCapture = true;
        options.debug.sceneCaptureKind = "BLOCK_ENTITY";
        options.debug.sceneCaptureFilter = "x=-23;y=64;z=71;dimension=-1";
        options.debug.sceneCaptureStacks = false;
        options.debug.sceneCapturePixels = true;
        options.save();

        SodiumGameOptions loaded = SodiumGameOptions.load(testConfigName);
        assertTrue(loaded.debug.sceneCapture);
        assertEquals(options.debug.sceneCaptureKind, loaded.debug.sceneCaptureKind);
        assertEquals(options.debug.sceneCaptureFilter, loaded.debug.sceneCaptureFilter);
        assertFalse(loaded.debug.sceneCaptureStacks);
        assertTrue(loaded.debug.sceneCapturePixels);
    }

    @Test
    void olderDiagnosticConfigurationPreservesManualRecordingChoices() throws IOException {
        Files.writeString(testConfigPath, """
                {"debug":{"low_frame_monitoring":true,"low_frame_before_seconds":8,
                "profiler_itt":true,"profiler_nvtx":true,"profiler_signpost":true,"profiler_jfr":true,
                "jfr_recording":true,"jfr_history_seconds":75,"profiler_tracy":true}}
                """);

        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertTrue(options.debug.jfrRecording);
        assertTrue(options.debug.profilerTracy);
        assertEquals(75, options.debug.jfrHistorySeconds);
        options.save();

        SodiumGameOptions restored = SodiumGameOptions.load(testConfigName);
        assertTrue(restored.debug.jfrRecording);
        assertTrue(restored.debug.profilerTracy);
        assertEquals(options.debug.jfrHistorySeconds, restored.debug.jfrHistorySeconds);
    }

    @Test
    void explicitNullExclusionListKeepsTheFieldDefaults() throws IOException {
        Files.writeString(testConfigPath, "{\"performance\":{\"entity_shadow_replay_excluded_classes\":null}}");

        SodiumGameOptions loaded = SodiumGameOptions.load(testConfigName);

        assertEquals(new SodiumGameOptions().performance.entityShadowReplayExcludedClasses,
                loaded.performance.entityShadowReplayExcludedClasses);
    }

    @Test
    void legacyRendererSettingsDefaultToAutomaticOpenGlAndSaveTheSelectedVersion() throws IOException {
        Files.writeString(testConfigPath, """
                {"advanced":{"render_backend_sdl_gpu":true,"render_backend_driver":"vulkan"}}
                """);

        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(0, options.advanced.glVersion, "legacy options should keep probing OpenGL automatically");
        assertEquals(MacVulkanDriverChoice.AUTO, options.advanced.macVulkanDriver);
        options.advanced.glVersion = 45;
        options.save();

        SodiumGameOptions reloaded = SodiumGameOptions.load(testConfigName);
        assertEquals(options.advanced.glVersion, reloaded.advanced.glVersion);
        assertEquals(Choice.SDL_GPU, reloaded.advanced.renderBackend);
        assertEquals("vulkan", reloaded.advanced.renderBackendDriver);
    }

    @ParameterizedTest
    @CsvSource({"true, SDL_GPU", "false, OPENGL"})
    void migratesTheLegacyBackendFlagWithoutChangingTheSdlDriver(boolean enabled, Choice backend) throws IOException {
        selectConfig("actinium-options.toml");
        Files.writeString(testConfigPath, """
                [advanced]
                render_backend_sdl_gpu = %s
                render_backend_driver = "vulkan"
                """.formatted(enabled));
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(backend, options.advanced.renderBackend);
        options.save();

        var saved = new TomlParser().parse(Files.readString(testConfigPath));
        assertEquals(backend.name(), saved.get("advanced.render_backend"));
        assertEquals("vulkan", saved.get("advanced.render_backend_driver"));
        assertFalse(saved.contains("advanced.render_backend_sdl_gpu"));
    }

    @Test
    void nativeVulkanSurvivesReloadAndTakesPrecedenceOverTheOldSdlSwitch() throws IOException {
        selectConfig("actinium-options.toml");
        Files.writeString(testConfigPath, """
                [advanced]
                render_backend = "VULKAN"
                render_backend_sdl_gpu = true
                render_backend_driver = "metal"
                metal_presenter = false
                async_shader_compilation = false
                """);
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(Choice.VULKAN, options.advanced.renderBackend);
        options.save();
        SodiumGameOptions restored = SodiumGameOptions.load(testConfigName);
        assertEquals(Choice.VULKAN, restored.advanced.renderBackend);
        assertEquals("metal", restored.advanced.renderBackendDriver);
        assertFalse(restored.advanced.metalPresenter);
        assertFalse(restored.advanced.asyncShaderCompilation);
    }

    @Test
    void macVulkanSelectionSurvivesTomlReloadIndependentlyOfSdlDriver() throws IOException {
        selectConfig("actinium-options.toml");
        Files.writeString(testConfigPath, """
                [advanced]
                render_backend_driver = "vulkan"
                mac_vulkan_driver = "KOSMICKRISP"
                """);
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(MacVulkanDriver.Driver.KOSMICKRISP, options.advanced.macVulkanDriver.driver());
        options.advanced.macVulkanDriver = MacVulkanDriverChoice.MOLTENVK;
        options.save();

        SodiumGameOptions restored = SodiumGameOptions.load(testConfigName);
        assertEquals(MacVulkanDriver.Driver.MOLTENVK, restored.advanced.macVulkanDriver.driver());
        assertEquals("vulkan", restored.advanced.renderBackendDriver);
    }

    @Test
    void unknownMacVulkanChoiceUsesAutomaticSelectionAndPreservesOtherSettings() throws IOException {
        Files.writeString(testConfigPath, """
                {"advanced":{"mac_vulkan_driver":"UNKNOWN","render_backend_driver":"metal"}}
                """);
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        assertEquals(MacVulkanDriverChoice.AUTO, options.advanced.macVulkanDriver);
        assertNull(options.advanced.macVulkanDriver.driver());
        assertEquals("metal", options.advanced.renderBackendDriver);
    }

    @Test
    void performanceIndicatorSurvivesASaveAndReload() {
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        options.performanceIndicator.enabled = true;
        options.performanceIndicator.refreshIntervalMillis = 1250;
        options.performanceIndicator.rows = new ArrayList<>(List.of("gpu", "fps", "memory"));

        options.save();

        SodiumGameOptions reloaded = SodiumGameOptions.load(testConfigName);
        assertTrue(reloaded.performanceIndicator.enabled);
        assertEquals(1250, reloaded.performanceIndicator.refreshIntervalMillis);
        assertEquals(List.of("gpu", "fps", "memory"), reloaded.performanceIndicator.rows);
    }

    @Test
    void emptyPerformanceIndicatorRowsStayEmptyAfterReload() {
        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);
        options.performanceIndicator.rows = new ArrayList<>();

        options.save();

        assertTrue(SodiumGameOptions.load(testConfigName).performanceIndicator.rows.isEmpty());
    }

    @Test
    void storedPerformanceIndicatorKeysPopulateTheSettings() throws IOException {
        Files.writeString(
            testConfigPath,
            "{\"performance_indicator\": {\"enabled\": true, \"refresh_interval_millis\": 1250, "
                + "\"rows\": [\"memory\", \"fps\"]}}",
            StandardCharsets.UTF_8
        );

        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);

        assertTrue(options.performanceIndicator.enabled);
        assertEquals(1250, options.performanceIndicator.refreshIntervalMillis);
        assertEquals(List.of("memory", "fps"), options.performanceIndicator.rows);
    }

    @Test
    void nullPerformanceIndicatorRowsRestoreTheDefaultRow() throws IOException {
        Files.writeString(testConfigPath, "{\"performance_indicator\": {\"rows\": null}}", StandardCharsets.UTF_8);

        SodiumGameOptions options = SodiumGameOptions.load(testConfigName);

        assertEquals(List.of("fps"), options.performanceIndicator.rows);
    }
}
