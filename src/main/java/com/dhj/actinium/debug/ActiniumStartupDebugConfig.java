package com.dhj.actinium.debug;

import cc.sirrus.modernconfig.api.ConfigFile;
import cc.sirrus.modernconfig.api.ConfigFormat;
import cc.sirrus.modernconfig.api.ModernConfigApi;
import cc.sirrus.modernconfig.core.ConfigPathResolver;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads debug options needed before the normal runtime configuration is available.
 * Backed by {@code cc.sirrus.modernconfig} so both {@code .json5} and {@code .json}
 * (including commented files) work seamlessly during early startup.
 */
public final class ActiniumStartupDebugConfig {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumStartupDebugConfig");
    private static final String[] CANDIDATE_FILES = {
        "actinium-options.json5",
        "actinium-options.json",
        "embeddium-options.json"
    };
    private static final Snapshot SNAPSHOT = loadSnapshot(ConfigPathResolver.resolveConfigDir());
    private static final boolean LWJGL_DEBUG = resolveLwjglDebug(System.getProperty("actinium.lwjglDebug"), SNAPSHOT.enableLwjglDebug);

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
        return getBooleanOverride("actinium.redirectorDebug", SNAPSHOT.redirectorDebug);
    }

    public static boolean enableRedirectorLogSpam() {
        return getBooleanOverride("angelica.redirectorLogspam", SNAPSHOT.redirectorLogSpam);
    }

    public static boolean enableClassDump() {
        return getBooleanOverride("angelica.dumpClass", SNAPSHOT.classDump);
    }

    private static boolean getBooleanOverride(String property, boolean fallback) {
        String override = System.getProperty(property);
        return override != null ? Boolean.parseBoolean(override) : fallback;
    }

    static boolean resolveLwjglDebug(String override, boolean configured) {
        return override != null ? Boolean.parseBoolean(override) : configured;
    }

    static Snapshot loadSnapshot(Path configDir) {
        for (String candidate : CANDIDATE_FILES) {
            Path path = configDir.resolve(candidate);
            if (!Files.isRegularFile(path)) {
                continue;
            }
            try (ConfigFile file = ModernConfigApi.builder("actinium")
                    .directory(configDir)
                    .format(ConfigFormat.AUTO)
                    .fileName(candidate)
                    .open()) {
                return new Snapshot(
                    file.getBoolean("debug.enable_redirector_debug", false),
                    file.getBoolean("debug.enable_redirector_log_spam", false),
                    file.getBoolean("debug.enable_redirector_class_dump", false),
                    file.getBoolean("debug.enable_lwjgl_debug", false)
                );
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to read startup debug options from {}", path, e);
                return Snapshot.DEFAULT;
            }
        }
        return Snapshot.DEFAULT;
    }

    record Snapshot(boolean redirectorDebug, boolean redirectorLogSpam, boolean classDump, boolean enableLwjglDebug) {
        static final Snapshot DEFAULT = new Snapshot(false, false, false, false);
    }
}
