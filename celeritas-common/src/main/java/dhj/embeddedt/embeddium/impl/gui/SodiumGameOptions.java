package dhj.embeddedt.embeddium.impl.gui;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.SerializedName;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions.Choice;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import com.gtnewhorizons.angelica.glsm.streaming.StreamingUploader;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import dhj.embeddedt.embeddium.api.options.structure.OptionStorage;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import dhj.embeddedt.embeddium.impl.gui.options.TextProvider;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.texture.TexelSampling;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class SodiumGameOptions implements OptionStorage<SodiumGameOptions> {
    private static final Logger LOGGER = LogManager.getLogger();

    /** Retained for older configuration files; page availability follows the artifact. */
    public boolean enableDebugTab = false;

    public final QualitySettings quality = new QualitySettings();
    public final AdvancedSettings advanced = new AdvancedSettings();
    public final PerformanceSettings performance = new PerformanceSettings();
    public final NotificationSettings notifications = new NotificationSettings();
    public final DebugSettings debug = new DebugSettings();
    public final WindowSettings window = new WindowSettings();
    public final ReducerSettings reducer = new ReducerSettings();
    public final PerformanceIndicatorSettings performanceIndicator = new PerformanceIndicatorSettings();
    public final ResourcePackSettings resourcePacks = new ResourcePackSettings();

    public static final class ResourcePackSettings {
        public boolean connectedTextures = true;
        public boolean naturalTextures = true;
        public boolean ctmModTextures = true;
        public boolean ctmConnectInside;
        public boolean emissive = true;
        public boolean cit = true;
        public boolean customColors = true;
        public boolean randomEntities = true;
        public boolean customSky = true;
        public boolean extendedTextures = true;
        public boolean customGuis = true;
        public boolean customEntityModels = true;
        public boolean continuityOptionsImported;
    }

    private boolean readOnly;

    private GameOptionsFile file;

    public static SodiumGameOptions defaults() {
        var options = new SodiumGameOptions();
        options.file = new GameOptionsFile(Paths.get("config", GameOptionsFile.FILE_NAME));

        return options;
    }

    @Override
    public SodiumGameOptions getData() {
        return this;
    }

    @Override
    public void save() {
        try {
            this.writeChanges();
        } catch (IOException e) {
            throw new RuntimeException("Couldn't save configuration changes", e);
        }

        LOGGER.info("Flushed changes to Actinium configuration");
    }

    private static SodiumGameOptions read(JsonObject json) {
        SodiumGameOptions config = GSON.fromJson(json, SodiumGameOptions.class);
        if (!(json.get("advanced") instanceof JsonObject advanced && advanced.has("ignore_framebuffer_errors"))) {
            config.advanced.ignoreFramebufferErrors = config.debug.ignoreFramebufferErrors;
        }
        if (json.get("performance") instanceof JsonObject performance && !performance.has("translucency_mode")) {
            // Prefer the versioned key written by Actinium when both legacy keys are present.
            var legacy = performance.has("use_translucent_face_sorting_v2")
                ? performance.get("use_translucent_face_sorting_v2")
                : performance.get("use_translucent_face_sorting");
            if (legacy instanceof JsonPrimitive value && value.isBoolean()) {
                config.performance.translucencyMode = value.getAsBoolean() ? TranslucencyMode.FAST : TranslucencyMode.OFF;
            }
        }
        if (config.performance.translucencyMode == null) {
            config.performance.translucencyMode = TranslucencyMode.FAST;
        }
        if (config.advanced.multiDrawMode == null) {
            config.advanced.multiDrawMode = MultiDrawMode.AUTO;
        }
        if (json.get("advanced") instanceof JsonObject advanced && !advanced.has("render_backend")
                && advanced.get("render_backend_sdl_gpu") instanceof JsonPrimitive legacy && legacy.isBoolean()) {
            config.advanced.renderBackend = legacy.getAsBoolean() ? Choice.SDL_GPU : Choice.OPENGL;
        }
        if (config.advanced.renderBackend == null) {
            LOGGER.warn("Invalid advanced.render_backend value, using OPENGL");
            config.advanced.renderBackend = Choice.OPENGL;
        }
        if (config.advanced.macVulkanDriver == null) {
            LOGGER.warn("Invalid advanced.mac_vulkan_driver value, using AUTO");
            config.advanced.macVulkanDriver = MacVulkanDriverChoice.AUTO;
        }
        if (config.quality.mipmapGeneration == null) {
            LOGGER.warn("Invalid quality.mipmap_generation value, using CELERITAS");
            config.quality.mipmapGeneration = MipmapGeneration.CELERITAS;
        }
        // RGSS previously enabled linear filtering on the block atlas.
        if (config.quality.useRgssTextureFiltering && !json.getAsJsonObject("quality").has("texel_sampling")) {
            config.quality.texelSampling = TexelSampling.LINEAR;
        } else if (config.quality.texelSampling == null) {
            LOGGER.warn("Invalid quality.texel_sampling value, using NEAREST");
            config.quality.texelSampling = TexelSampling.NEAREST;
        }
        return config;
    }

    public static class PerformanceSettings {
        public int chunkBuilderThreads = 0;
        public boolean trimChunkBuildScratch = true;
        @SerializedName("always_defer_chunk_updates_v2") // this will reset the option in older configs
        public boolean alwaysDeferChunkUpdates = true;

        public boolean animateOnlyVisibleTextures = true;
        public boolean useEntityCulling = true;
        public int droppedItemLimit = 256;
        public boolean useFogOcclusion = true;
        public boolean useBlockFaceCulling = true;
        public boolean useHiddenFluidCulling = true;
        public boolean useCompactVertexFormat = true;
        public boolean useVertexPulling = true;
        public TranslucencyMode translucencyMode = TranslucencyMode.FAST;
        public boolean blockEntitiesBeforeTranslucentTerrain = true;
        public boolean useRenderPassOptimization = true;
        public boolean useRenderPassConsolidation = true;
        public boolean useFasterClouds = true;
        public boolean useNoErrorGLContext = true;
        public int loadingScreenFramerateLimit = 60;

        public boolean useFastBlockRenderer = true;
        /** Blocks whose geometry must be captured on the render thread, as {@code namespace:block} ids. */
        public List<String> deferredBlockIds = new ArrayList<>();

        /** Batches entity model parts, items and shadows on the fixed-function passes. */
        public boolean enableEntityBatching = true;
        /** Draws cuboid model parts from a shared unit cube instead of per-part geometry. */
        public boolean enableCubeInstancing = true;
        /** Stores shared cube descriptions and computes instance geometry on the active GPU backend. */
        public boolean enableGpuCubeData = false;

        public boolean enableGpuShadowProjection = false;
        /** Keeps texture-dependent geometry variants with fully transparent faces removed. */
        public boolean enableModelFaceCulling = false;
        /** Stitches one texture atlas across entity and block entity models so different textures batch together. */
        public boolean enableEntityTextureAtlas = true;
        /** Replays entity draws recorded in the shader shadow pass instead of running the renderer again. */
        public boolean enableEntityShadowReplay = false;
        /** Entity classes that re-run their renderer in the main view instead of replaying shadow pass draws. */
        public List<String> entityShadowReplayExcludedClasses = new ArrayList<>(defaultEntityShadowReplayExcludedClasses());
        public List<String> glowDepthReplayExcludedClasses = new ArrayList<>();

        /**
         * {@return the exclusion list a fresh configuration starts with}. The load path restores the same list when the
         * file carries an explicit null, so a hand-edited null cannot drop the classes the shipped defaults exclude.
         */
        static List<String> defaultEntityShadowReplayExcludedClasses() {
            return List.of(
                    "twilightforest.entity.passive.EntityTFMobileFirefly",
                    "gregtech.common.entity.EntityDrone");
        }

        /** Upper bound for cached item meshes; larger values trade memory for fewer rebuilds. */
        public int itemRendererCacheSize = 512;
        public AsyncOcclusionMode asyncOcclusionMode = AsyncOcclusionMode.EVERYTHING;
        public boolean useRasterOcclusionCulling = true;
        public GpuCullingMode gpuCullingMode = GpuCullingMode.COMPUTE;
    }

    public static class AdvancedSettings {
        public boolean ignoreFramebufferErrors = false;
        /** Outlands fixes the rendering API when creating the next window. */
        public Choice renderBackend = Choice.OPENGL;
        /** Uses a Metal layer for native Vulkan presentation on macOS. */
        public boolean metalPresenter = true;
        /** Allows a world draw to wait for a later frame while its graphics pipeline compiles. */
        public boolean asyncShaderCompilation = true;
        /** Preferred SDL GPU driver; an empty value selects the platform default. */
        public String renderBackendDriver = "";
        /** Selects the Vulkan implementation independently of SDL's graphics API. */
        public MacVulkanDriverChoice macVulkanDriver = MacVulkanDriverChoice.AUTO;
        /** OpenGL core profile ceiling as major * 10 + minor. Zero probes from the platform maximum. */
        public int glVersion = 0;
        /** Limits queued GPU frames and their associated resource lifetime. */
        public int sdlGpuFramesInFlight = 2;
        /** Presents GPU frames on a separate executor. */
        public boolean sdlGpuPresenterThread = true;
        /** Writes zero to shader pack fragment color outputs before running the original shader. */
        public boolean sdlGpuInitializeFragmentOutputs = false;
        /** Keeps coplanar overlays aligned across SDL GPU vertex shaders. */
        public boolean sdlGpuPrecisePosition = true;
        public boolean enableMemoryTracing = false;
        public boolean useAdvancedStagingBuffers = true;
        public boolean disableIncompatibleModWarnings = false;
        public boolean allowDirectMemoryAccess = true;
        public boolean enableDeferredBatching = true;
        public boolean useParticleCulling = true;
        public boolean useModelRendererBatching = true;
        public boolean useModelRendererDisplayLists = true;
        public boolean useFastLitItemRendering = true;
        public boolean useFastLitItemDisplayLists = true;
        public boolean useInstancedWeather = true;

        public int cpuRenderAheadLimit = 0;
        public MultiDrawMode multiDrawMode = MultiDrawMode.AUTO;
        /** Allows reuse of retired CPU terrain command buffers when the driver is compatible. */
        public boolean reuseIndirectTerrainBuffers = true;
        public StreamingUploadStrategy streamingUploadStrategy = StreamingUploadStrategy.MAP_BUFFER_RANGE;
    }

    public static class QualitySettings {
        public GraphicsQuality weatherQuality = GraphicsQuality.DEFAULT;
        public GraphicsQuality leavesQuality = GraphicsQuality.DEFAULT;
        public MipmapGeneration mipmapGeneration = MipmapGeneration.CELERITAS;

        public boolean enableVignette = true;

        /** Uses camera-radial distance for vanilla fog instead of distance along the view plane. */
        public boolean circularFog = false;
        public boolean modernLavaFog = false;

        // Vanilla widens the field of view while sprinting/flying and narrows it while drawing a bow.
        // That factor only reaches the projection matrix when getFOVModifier is called with
        // useFOVSetting=true, so disabling this drops the dynamic factor while leaving the vanilla
        // underwater and death-camera scaling untouched.
        public boolean dynamicFov = true;

        @SerializedName("use_quad_normals_for_shading_v2")
        public boolean useQuadNormalsForShading = true;

        public int chunkFadeInDuration = 0;

        public TexelSampling texelSampling = TexelSampling.NEAREST;
        public boolean useRgssTextureFiltering = false;
        public int terrainAnisotropy = 1;

        public int legacyBiomeBlendRadius = 3;

        // Biome color position noise (issue #56, inspired by Ambient Environment). Applied after
        // biome blending so the per-position variation survives blend averaging, with a
        // multiplicative factor of 1 +/- intensity so the result stays centered on the mean.
        public GuiSupersampling guiBlockSupersampling = GuiSupersampling.OFF;

        public boolean useBiomeColorNoise = true;
        public float biomeColorNoiseGrassIntensity = 0.08F;
        public float biomeColorNoiseFoliageIntensity = 0.08F;
        public float biomeColorNoiseWaterIntensity = 0.08F;

        // Zero keeps the vanilla render distance; a larger value widens the cloud disc beyond the terrain
        // render distance so the layer stays populated when the player looks at the horizon.
        public int cloudRenderDistanceChunks = 0;

        // Multiplies the cloud cell footprint. One matches the vanilla 12x12 fancy cell.
        public int cloudScale = 1;

        /** Renders the enchantment glint on items held in the world; disabling it hides world glint entirely. */
        public boolean glintWorld = true;
        public int glintSpeed = 50;
        public int glintStrength = 100;
    }

    /** Atlas sample factors offered for GUI item rendering; the shader accepts powers of two up to sixteen. */
    public enum GuiSupersampling implements TextProvider {
        OFF(1, "options.actinium.guiSupersampling.off"),
        X2(2, "options.actinium.guiSupersampling.x2"),
        X4(4, "options.actinium.guiSupersampling.x4"),
        X8(8, "options.actinium.guiSupersampling.x8"),
        X16(16, "options.actinium.guiSupersampling.x16");

        private final int samples;
        private final String translationKey;

        GuiSupersampling(int samples, String translationKey) {
            this.samples = samples;
            this.translationKey = translationKey;
        }

        public int samples() {
            return samples;
        }

        @Override
        public TextComponent getLocalizedName() {
            return TextComponent.translatable(translationKey);
        }
    }

    public static class NotificationSettings {
        public boolean forceDisableDonationPrompts = false;

        public boolean hasClearedDonationButton = false;
        public boolean hasSeenDonationPrompt = false;
    }

    public static class DebugSettings {
        /** Allows manual render recordings from video settings without automatically starting one. */
        public boolean sceneCapture = false;
        /** Exact subject kind and semicolon-separated field selection for the next recording. */
        public String sceneCaptureKind = "ANY";
        public String sceneCaptureFilter = "";
        /** Evidence selections are frozen when a manual recording is requested. */
        public boolean sceneCaptureState = true;
        public boolean sceneCaptureChanges = true;
        public boolean sceneCaptureStacks = true;
        public boolean sceneCaptureResources = true;
        public boolean sceneCapturePixels = false;

        /** Applies the artifact gate before manual scene recording can be armed. */
        public boolean enableSceneCapture() {
            return DebugCapabilities.isAvailable() && sceneCapture;
        }

        /** Selects JGDT outputs without initializing unselected native libraries. */
        public boolean profilerTracy = false;
        /** Enables JGDT's periodic JVM memory, thread and GC metrics. */
        public boolean profilerJvmMetrics = false;
        /** Publishes OpenGL timestamps through the selected Tracy backend. */
        public boolean profilerTracyGpu = false;
        /** Selects RenderDoc loading before graphics device creation. */
        public boolean renderDoc = false;
        /** Enables the Vulkan implicit capture layer before instance creation. */
        public boolean renderDocVulkanLayer = false;
        /** Optional RenderDoc runtime library or installation directory. */
        public String renderDocPath = "";

        /** Starts a user-controlled JFR recording. */
        public boolean jfrRecording = false;
        /** Maximum age of retained JFR chunks. */
        public int jfrHistorySeconds = 120;
        /** Maximum retained JFR chunk size, in MiB. */
        public int jfrHistoryMiB = 256;

        /** Enables game instrumentation when a user selects Tracy or JFR. */
        public boolean collectCpuProfiles() {
            return DebugCapabilities.isAvailable() && (profilerTracy || jfrRecording);
        }

        public boolean enableCrashRecording = false;

        /** Applies the diagnostic artifact gate to the saved crash-recording choice. */
        public boolean enableCrashRecording() {
            return DebugCapabilities.isAvailable() && enableCrashRecording;
        }

        /** Enters the most recently played local world once after the title screen opens. */
        public boolean autoEnterRecentWorld = false;
        /** Seconds to render after the world and player are ready before a benchmark begins. */
        public int benchmarkWarmupSeconds = 30;
        /** Benchmark duration in seconds; zero keeps the entered world open. */
        public int benchmarkDurationSeconds = 0;
        public boolean ignoreFramebufferErrors = false;
        public boolean enableLwjglDebug = false;
        public boolean enableFrameGlErrorCheck = false;
        public boolean enablePostRenderGlErrorCheck = false;
        public boolean disableErrorChecks = false;
        public boolean enableRedirectorDebug = false;
        public boolean enableRedirectorLogSpam = false;
        public boolean enableRedirectorClassDump = false;

        /** Applies artifact availability without changing the saved choice. */
        public boolean autoEnterRecentWorld() {
            return DebugCapabilities.isAvailable() && autoEnterRecentWorld;
        }


        /** Applies artifact availability without changing the saved choice. */
        public boolean enableLwjglDebug() {
            return DebugCapabilities.isAvailable() && enableLwjglDebug;
        }



        /** Enables GPU queries only when Tracy and its GPU timeline are selected. */
        public boolean collectGpuProfiles() {
            return DebugCapabilities.isAvailable() && profilerTracy && profilerTracyGpu;
        }

        /** Applies artifact availability without changing the saved choice. */
        public boolean enableFrameGlErrorCheck() {
            return DebugCapabilities.isAvailable() && enableFrameGlErrorCheck;
        }

        /** Applies artifact availability without changing the saved choice. */
        public boolean enablePostRenderGlErrorCheck() {
            return DebugCapabilities.isAvailable() && enablePostRenderGlErrorCheck;
        }

        /** Applies artifact availability without changing the saved choice. */
        public boolean disableErrorChecks() {
            return DebugCapabilities.isAvailable() && disableErrorChecks;
        }

        /** Applies artifact availability without changing the saved choice. */
        public boolean enableRedirectorDebug() {
            return DebugCapabilities.isAvailable() && enableRedirectorDebug;
        }

        /** Applies artifact availability without changing the saved choice. */
        public boolean enableRedirectorLogSpam() {
            return DebugCapabilities.isAvailable() && enableRedirectorLogSpam;
        }

        /** Applies artifact availability without changing the saved choice. */
        public boolean enableRedirectorClassDump() {
            return DebugCapabilities.isAvailable() && enableRedirectorClassDump;
        }
    }

    public static class WindowSettings {
        public String fullscreenMode;
        public String lastFullscreenMode;
        /** Minecraft stores whether VSync is enabled. This selects how synchronized frames are presented. */
        public boolean preferMailbox;
    }

    /**
     * Frame-rate and volume reductions applied while the window is unfocused, minimized or idle.
     * Frame limits are frames per second, volumes are percentages of the user's setting; the
     * reducer that consumes them lives in the root project.
     */
    public static class ReducerSettings {
        public boolean enabled = false;
        public int unfocusedFpsLimit = 10;
        public int idleFpsLimit = 30;
        public int guiWorldFpsLimit = 15;
        public int idleTimeoutMinutes = 5;
        public boolean limitMenuFrameRate = true;
        public int unfocusedVolume = 100;
        public int idleVolume = 100;
        public int minimizedVolume = 100;
    }

    /** On-screen performance indicator state, persisted under {@code performance_indicator}. */
    public static class PerformanceIndicatorSettings {
        private static final int REFRESH_MIN_MILLIS = 100;
        private static final int REFRESH_MAX_MILLIS = 2000;
        private static final int REFRESH_STEP_MILLIS = 100;
        private static final int DEFAULT_REFRESH_MILLIS = 500;

        /** Row ids used until the player picks a layout, and when a loaded config stored none. */
        private static final List<String> DEFAULT_ROWS = List.of("fps");

        public boolean enabled = false;
        public int refreshIntervalMillis = DEFAULT_REFRESH_MILLIS;
        public List<String> rows = new ArrayList<>(DEFAULT_ROWS);

        /** Minimum refresh interval exposed to option controls. */
        public static int refreshMinMillis() {
            return REFRESH_MIN_MILLIS;
        }

        /** Maximum refresh interval exposed to option controls. */
        public static int refreshMaxMillis() {
            return REFRESH_MAX_MILLIS;
        }

        /** Step used by the refresh interval slider. */
        public static int refreshStepMillis() {
            return REFRESH_STEP_MILLIS;
        }
    }

    public static void writeToDisk(SodiumGameOptions config) throws IOException {
        if (config.isReadOnly()) {
            throw new IllegalStateException("Config file is read-only");
        }

        config.file.write(GSON.toJsonTree(config).getAsJsonObject());
    }

    public enum GraphicsQuality implements TextProvider {
        // "options.gamma.default" is a 1.13+ key absent from 1.12.2; use the
        // vanilla flat-world preset key which exists on 1.12.2 instead.
        DEFAULT("generator.default"),
        FANCY("options.clouds.fancy"),
        FAST("options.clouds.fast");

        private final TextComponent name;

        GraphicsQuality(String name) {
            this.name = TextComponent.translatable(name);
        }

        GraphicsQuality(List<String> names) {
            this.name = TextComponent.translatable(names);
        }

        @Override
        public TextComponent getLocalizedName() {
            return this.name;
        }

        public boolean isFancy(boolean fancyGraphics) {
            return (this == FANCY) || (this == DEFAULT && fancyGraphics);
        }
    }

    public enum StreamingUploadStrategy implements TextProvider {
        BUFFER_DATA(StreamingUploader.UploadStrategy.BUFFER_DATA, "sodium.options.streaming_upload_strategy.buffer_data"),
        BUFFER_SUB_DATA(StreamingUploader.UploadStrategy.BUFFER_SUB_DATA, "sodium.options.streaming_upload_strategy.buffer_sub_data"),
        MAP_BUFFER_RANGE(StreamingUploader.UploadStrategy.MAP_BUFFER_RANGE, "sodium.options.streaming_upload_strategy.map_buffer_range");

        private final StreamingUploader.UploadStrategy glsmStrategy;
        private final TextComponent name;

        StreamingUploadStrategy(StreamingUploader.UploadStrategy glsmStrategy, String translationKey) {
            this.glsmStrategy = glsmStrategy;
            this.name = TextComponent.translatable(translationKey);
        }

        public StreamingUploader.UploadStrategy glsmStrategy() {
            return this.glsmStrategy;
        }

        @Override
        public TextComponent getLocalizedName() {
            return this.name;
        }
    }

    private static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .serializeNulls()
            .excludeFieldsWithModifiers(Modifier.PRIVATE)
            .create();

    /**
     * Driver identifiers understood by SDL, exposed without depending on a native backend.
     */
    public enum SdlGpuDriver implements TextProvider {
        AUTO("", "options.actinium.sdl_driver.auto"),
        VULKAN("vulkan", "options.actinium.sdl_driver.vulkan"),
        DIRECT3D12("direct3d12", "options.actinium.sdl_driver.direct3d12"),
        METAL("metal", "options.actinium.sdl_driver.metal");

        /**
         * Shared declaration-order values; callers must not modify this array.
         */
        public static final SdlGpuDriver[] VALUES = values();

        private final String id;
        private final String translationKey;

        SdlGpuDriver(String id, String translationKey) {
            this.id = id;
            this.translationKey = translationKey;
        }

        public static SdlGpuDriver fromId(String id) {
            for (SdlGpuDriver driver : VALUES) {
                if (driver.id.equals(id)) return driver;
            }
            throw new IllegalArgumentException("Unknown SDL GPU driver: " + id);
        }

        public String id() {
            return id;
        }

        @Override
        public TextComponent getLocalizedName() {
            return TextComponent.translatable(translationKey);
        }
    }

    public enum MacVulkanDriverChoice implements TextProvider {
        AUTO(null, "options.actinium.sdl_driver.auto"),
        KOSMICKRISP(MacVulkanDriver.Driver.KOSMICKRISP, "options.actinium.graphics.macvulkan.choice.kosmickrisp"),
        MOLTENVK(MacVulkanDriver.Driver.MOLTENVK, "options.actinium.graphics.macvulkan.choice.moltenvk");

        private final MacVulkanDriver.Driver driver;
        private final String translationKey;

        MacVulkanDriverChoice(MacVulkanDriver.Driver driver, String translationKey) {
            this.driver = driver;
            this.translationKey = translationKey;
        }

        public MacVulkanDriver.Driver driver() {
            return driver;
        }

        public static MacVulkanDriverChoice of(MacVulkanDriver.Driver driver) {
            for (MacVulkanDriverChoice choice : values()) {
                if (choice.driver == driver) return choice;
            }
            throw new IllegalArgumentException("Unknown macOS Vulkan driver: " + driver);
        }

        @Override
        public TextComponent getLocalizedName() {
            return TextComponent.translatable(translationKey);
        }
    }

    public static SodiumGameOptions load() {
        return load(GameOptionsFile.FILE_NAME);
    }

    public static SodiumGameOptions load(String name) {
        Path path = Paths.get("config", name);
        GameOptionsFile file = new GameOptionsFile(path);
        SodiumGameOptions config;
        try {
            config = read(file.read());
            if (file.isMigrationPending()) {
                config.setReadOnly();
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            LOGGER.error("Could not load {}; using read-only default settings", path, e);
            config = new SodiumGameOptions();
            config.setReadOnly();
        }
        config.file = file;
        config.notifications.forceDisableDonationPrompts = false;

        if (config.advanced.streamingUploadStrategy == null) {
            config.advanced.streamingUploadStrategy = StreamingUploadStrategy.MAP_BUFFER_RANGE;
        }

        if (config.performance.deferredBlockIds == null) {
            config.performance.deferredBlockIds = new ArrayList<>();
        }

        if (config.performance.entityShadowReplayExcludedClasses == null) {
            config.performance.entityShadowReplayExcludedClasses =
                    new ArrayList<>(PerformanceSettings.defaultEntityShadowReplayExcludedClasses());
        }
        if (config.performance.glowDepthReplayExcludedClasses == null) {
            config.performance.glowDepthReplayExcludedClasses = new ArrayList<>();
        }

        if (config.performanceIndicator.rows == null) {
            config.performanceIndicator.rows = new ArrayList<>(PerformanceIndicatorSettings.DEFAULT_ROWS);
        }

        for (var values : List.of(config.performance.deferredBlockIds, config.performance.entityShadowReplayExcludedClasses,
                config.performance.glowDepthReplayExcludedClasses, config.performanceIndicator.rows)) {
            if (values.removeIf(Objects::isNull)) {
                LOGGER.warn("Removed null list entries from configuration for {}", path);
            }
        }

        try {
            if (!config.isReadOnly() && file.shouldWriteAfterLoad()) {
                config.writeChanges();
            }
        } catch (IOException e) {
            throw new RuntimeException("Couldn't update config file", e);
        }

        return config;
    }

    @Deprecated
    public void writeChanges() throws IOException {
        writeToDisk(this);
    }

    public boolean isReadOnly() {
        return this.readOnly;
    }

    public void setReadOnly() {
        this.readOnly = true;
    }

    public String getFileName() {
        return this.file.path.getFileName().toString();
    }
}
