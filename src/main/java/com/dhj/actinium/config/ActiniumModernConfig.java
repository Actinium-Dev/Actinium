package com.dhj.actinium.config;

import cc.sirrus.modernconfig.api.ConfigFile;
import cc.sirrus.modernconfig.api.ConfigFormat;
import cc.sirrus.modernconfig.api.ConfigLayer;
import cc.sirrus.modernconfig.api.ConfigStorage;
import cc.sirrus.modernconfig.api.MixinConfig;
import cc.sirrus.modernconfig.api.ModernConfigApi;
import cc.sirrus.modernconfig.core.ConfigPathResolver;
import dhj.embeddedt.embeddium.impl.gui.GameOptionsFile;

import java.nio.file.Path;

/**
 * Shared {@code cc.sirrus.modernconfig} Layer 1 facade for Actinium.
 * Provides early boot-time mixin switches, commented JSON5/JSON config files,
 * and layered single-file resolution for unified GPU/SoC hardware presets.
 */
public final class ActiniumModernConfig {
    private static final String OWNER_ID = "actinium";
    public static final String HARDWARE_FILE_NAME = "actinium-hardware.json5";
    public static final String PACK_HARDWARE_FILE_NAME = "pack-actinium-hardware.json5";
    private static volatile ConfigLayer activeLayer = ConfigLayer.USER;

    private ActiniumModernConfig() {
    }

    /** Returns the active configuration editing layer (SYSTEM, PACK, or USER). */
    public static ConfigLayer activeLayer() {
        return activeLayer;
    }

    /** Sets the active configuration editing layer for Actinium's config UI switcher. */
    public static void setActiveLayer(ConfigLayer layer) {
        if (layer != null) {
            activeLayer = layer;
        }
    }

    /** Resolves the backing options file path for the specified configuration layer. */
    public static Path resolveOptionsPath(ConfigLayer layer) {
        if (layer == ConfigLayer.SYSTEM) {
            return ConfigPathResolver.resolveSystemConfigDir().resolve(GameOptionsFile.FILE_NAME);
        }
        if (layer == ConfigLayer.PACK) {
            return ConfigPathResolver.resolveConfigDir().resolve("pack-" + GameOptionsFile.FILE_NAME);
        }
        return ConfigPathResolver.resolveConfigDir().resolve(GameOptionsFile.FILE_NAME);
    }

    /** Opens Actinium's boot-time mixin switch file ({@code config/actinium-mixins.toml}). */
    public static MixinConfig mixinConfig() {
        return MixinConfig.open(OWNER_ID, "actinium-mixins.toml");
    }

    /** Opens a MixinConfig at an explicit path (for unit tests). */
    public static MixinConfig mixinConfig(Path path) {
        return MixinConfig.openAt(path);
    }

    /** Opens a dedicated JSON5 or JSON configuration file in Minecraft's config directory. */
    public static ConfigFile openJson5(String fileName) {
        return ModernConfigApi.builder(OWNER_ID)
                .format(ConfigFormat.AUTO)
                .storage(ConfigStorage.INDEPENDENT)
                .fileName(fileName)
                .open();
    }

    /** Opens a pack-layered JSON5/JSON file ({@code pack-actinium.json5} overlaid by user file). */
    public static ConfigFile openLayeredJson5(String fileName) {
        return ModernConfigApi.builder(OWNER_ID)
                .format(ConfigFormat.AUTO)
                .storage(ConfigStorage.LAYERED)
                .fileName(fileName)
                .open();
    }

    /** Resolves the unified hardware profile manifest path for the specified configuration layer. */
    public static Path resolveHardwareProfilePath(ConfigLayer layer) {
        return resolveHardwareProfilePath(layer, ConfigPathResolver.resolveConfigDir(),
                ConfigPathResolver.resolveSystemConfigDir());
    }

    /** Testable overload resolving the unified hardware profile path against explicit config roots. */
    public static Path resolveHardwareProfilePath(ConfigLayer layer, Path configDir, Path systemConfigDir) {
        if (layer == ConfigLayer.SYSTEM) {
            return systemConfigDir.toAbsolutePath().normalize().resolve(HARDWARE_FILE_NAME);
        }
        if (layer == ConfigLayer.PACK) {
            return configDir.toAbsolutePath().normalize().resolve(PACK_HARDWARE_FILE_NAME);
        }
        return configDir.toAbsolutePath().normalize().resolve(HARDWARE_FILE_NAME);
    }
}
