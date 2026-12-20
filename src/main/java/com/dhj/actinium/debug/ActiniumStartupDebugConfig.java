package com.dhj.actinium.debug;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dhj.embeddedt.embeddium.impl.gui.GameOptionsFile;
import net.minecraft.launchwrapper.Launch;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Reads debug options before the normal runtime configuration is available. */
public final class ActiniumStartupDebugConfig {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumStartupDebugConfig");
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

    private static Path resolveConfigDir() {
        // ModernConfig's default directory lookup loads Forge classes before their remapper is installed.
        File gameDir = Launch.minecraftHome;
        return gameDir == null ? Paths.get("config") : gameDir.toPath().resolve("config");
    }

    static Snapshot loadSnapshot(Path configDir) {
        Path path = configDir.resolve(GameOptionsFile.FILE_NAME);
        try {
            JsonObject debug = new GameOptionsFile(path).read().getAsJsonObject("debug");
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
        } catch (IOException | RuntimeException | LinkageError e) {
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
