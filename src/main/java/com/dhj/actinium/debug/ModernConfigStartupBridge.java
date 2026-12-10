package com.dhj.actinium.debug;

import cc.sirrus.modernconfig.api.ConfigFile;
import cc.sirrus.modernconfig.api.ConfigFormat;
import cc.sirrus.modernconfig.api.ModernConfigApi;
import cc.sirrus.modernconfig.core.ConfigPathResolver;

import java.nio.file.Path;

/**
 * Isolates optional {@code cc.sirrus.modernconfig} references so early Forge startup
 * can load {@link ActiniumStartupDebugConfig} even when ModularUI is not yet on the classpath.
 */
final class ModernConfigStartupBridge {
    private ModernConfigStartupBridge() {
    }

    static Path resolveConfigDir() {
        return ConfigPathResolver.resolveConfigDir();
    }

    static ActiniumStartupDebugConfig.Snapshot loadSnapshot(Path configDir, String candidate) {
        try (ConfigFile file = ModernConfigApi.builder("actinium")
                .directory(configDir)
                .format(ConfigFormat.AUTO)
                .fileName(candidate)
                .open()) {
            return new ActiniumStartupDebugConfig.Snapshot(
                file.getBoolean("debug.enable_redirector_debug", false),
                file.getBoolean("debug.enable_redirector_log_spam", false),
                file.getBoolean("debug.enable_redirector_class_dump", false),
                file.getBoolean("debug.enable_lwjgl_debug", false),
                file.getBoolean("debug.render_doc", false),
                file.getBoolean("debug.render_doc_vulkan_layer", false),
                file.getString("debug.render_doc_path", "")
            );
        }
    }
}
