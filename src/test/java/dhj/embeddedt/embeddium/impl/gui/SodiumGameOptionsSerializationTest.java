package dhj.embeddedt.embeddium.impl.gui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        testConfigPath = testConfigDirectory.resolve("options.json");
        testConfigName = configDirectory.relativize(testConfigPath).toString();
    }

    @AfterEach
    void deleteTestConfig() throws IOException {
        Files.deleteIfExists(testConfigPath);
        Files.deleteIfExists(testConfigPath.resolveSibling(testConfigPath.getFileName() + ".tmp"));
        Files.deleteIfExists(testConfigDirectory);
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
        options.advanced.glVersion = 45;
        options.save();

        SodiumGameOptions reloaded = SodiumGameOptions.load(testConfigName);
        assertEquals(options.advanced.glVersion, reloaded.advanced.glVersion);
        assertTrue(reloaded.advanced.renderBackendSdlGpu);
        assertEquals("vulkan", reloaded.advanced.renderBackendDriver);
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
