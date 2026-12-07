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
 */
public final class ActiniumStartupDebugConfig {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumStartupDebugConfig");
    private static final Path CONFIG_PATH = Paths.get("config", "actinium-options.json");
    private static final Path LEGACY_CONFIG_PATH = Paths.get("config", "embeddium-options.json");
    private static final Snapshot SNAPSHOT = DebugEntrypoint.isAvailable() ? loadSnapshot() : Snapshot.DEFAULT;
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
    public static String ittPath() { return SNAPSHOT.ittPath; }

    private static Snapshot loadSnapshot() {
        Path path = Files.isRegularFile(CONFIG_PATH) ? CONFIG_PATH : LEGACY_CONFIG_PATH;
        if (!Files.isRegularFile(path)) {
            return Snapshot.DEFAULT;
        }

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
                getString(debug, "render_doc_path"),
                getString(debug, "profiler_itt_path")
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

    private record Snapshot(boolean redirectorDebug, boolean redirectorLogSpam, boolean classDump, boolean enableLwjglDebug,
                            boolean renderDoc, boolean renderDocVulkanLayer, String renderDocPath, String ittPath) {
        private static final Snapshot DEFAULT = new Snapshot(false, false, false, false, false, false, "", "");
    }
}
