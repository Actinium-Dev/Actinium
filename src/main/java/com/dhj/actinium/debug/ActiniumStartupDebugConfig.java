package com.dhj.actinium.debug;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Reads debug options needed before the normal runtime configuration is available.
 * Uses {@code cc.sirrus.modernconfig} when present on the classpath so {@code .json5}
 * files work during early startup, and falls back to Gson for vanilla Forge environments
 * where ModularUI is absent or loaded later.
 */
public final class ActiniumStartupDebugConfig {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumStartupDebugConfig");
    private static final String MODERN_CONFIG_MARKER = "cc/sirrus/modernconfig/api/ModernConfigApi.class";
    private static final String[] CANDIDATE_FILES = {
        "actinium-options.json5",
        "actinium-options.json",
        "embeddium-options.json"
    };
    private static final Snapshot SNAPSHOT = DebugEntrypoint.isAvailable() ? loadSnapshot(resolveConfigDir()) : Snapshot.DEFAULT;
    private static final boolean LWJGL_DEBUG = SNAPSHOT.enableLwjglDebug;

    private ActiniumStartupDebugConfig() {
    }

    /**
     * Returns whether startup must request an OpenGL debug context and install its driver callback.
     * This is intentionally separate from the runtime GL state checkpoint option.
     */
    public static boolean enableLwjglDebug() {
        return LWJGL_DEBUG;
    }

    public static boolean enableRedirectorDebug() {
        return SNAPSHOT.redirectorDebug;
    }

    public static boolean enableRedirectorLogSpam() {
        return SNAPSHOT.redirectorLogSpam;
    }

    public static boolean enableClassDump() {
        return SNAPSHOT.classDump;
    }

    public static boolean enableRenderDoc() { return SNAPSHOT.renderDoc; }
    public static boolean enableRenderDocVulkanLayer() { return SNAPSHOT.renderDocVulkanLayer; }
    public static String renderDocPath() { return SNAPSHOT.renderDocPath; }

    private static boolean isModernConfigAvailable() {
        ClassLoader loader = ActiniumStartupDebugConfig.class.getClassLoader();
        return loader != null && loader.getResource(MODERN_CONFIG_MARKER) != null;
    }

    private static Path resolveConfigDir() {
        if (isModernConfigAvailable()) {
            try {
                return ModernConfigStartupBridge.resolveConfigDir();
            } catch (LinkageError | RuntimeException e) {
                LOGGER.warn("Failed to resolve config directory via ModernConfig, falling back to ./config", e);
            }
        }
        return Paths.get("config");
    }

    static Snapshot loadSnapshot(Path configDir) {
        boolean modernConfig = isModernConfigAvailable();
        for (String candidate : CANDIDATE_FILES) {
            Path path = configDir.resolve(candidate);
            if (!Files.isRegularFile(path)) {
                continue;
            }
            if (modernConfig) {
                try {
                    return ModernConfigStartupBridge.loadSnapshot(configDir, candidate);
                } catch (LinkageError | RuntimeException e) {
                    LOGGER.warn("Failed to read startup debug options from {}", path, e);
                    return Snapshot.DEFAULT;
                }
            }
            if (!candidate.endsWith(".json")) {
                continue;
            }
            return loadSnapshotWithGson(path);
        }
        return Snapshot.DEFAULT;
    }

    private static Snapshot loadSnapshotWithGson(Path path) {
        try (Reader reader = Files.newBufferedReader(path)) {
            JsonElement root = new JsonParser().parse(reader);
            if (!root.isJsonObject()) {
                return Snapshot.DEFAULT;
            }
            JsonObject debug = root.getAsJsonObject().getAsJsonObject("debug");
            if (debug == null) {
                return Snapshot.DEFAULT;
            }
            return new Snapshot(
                getBoolean(debug, "enable_redirector_debug"),
                getBoolean(debug, "enable_redirector_log_spam"),
                getBoolean(debug, "enable_redirector_class_dump"),
                getBoolean(debug, "enable_lwjgl_debug"),
                getBoolean(debug, "render_doc"),
                getBoolean(debug, "render_doc_vulkan_layer"),
                getString(debug, "render_doc_path")
            );
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Failed to read startup debug options from {}", path, e);
            return Snapshot.DEFAULT;
        }
    }

    private static boolean getBoolean(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean() && element.getAsBoolean();
    }

    private static String getString(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null ? "" : element.getAsString();
    }

    record Snapshot(boolean redirectorDebug, boolean redirectorLogSpam, boolean classDump, boolean enableLwjglDebug,
                            boolean renderDoc, boolean renderDocVulkanLayer, String renderDocPath) {
        static final Snapshot DEFAULT = new Snapshot(false, false, false, false, false, false, "");
    }
}
