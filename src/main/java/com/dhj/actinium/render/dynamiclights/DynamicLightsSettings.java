package com.dhj.actinium.render.dynamiclights;

import net.minecraft.entity.Entity;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.registries.GameData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Client settings stored in the standalone addon's Forge configuration file. */
public final class DynamicLightsSettings {
    private static final Logger LOGGER = LogManager.getLogger("Actinium Dynamic Lights");

    public enum Mode {
        OFF(0), SLOW(10), FAST(5), REALTIME(1);

        /**
         * Shared declaration-order values; callers must not modify this array.
         */
        public static final Mode[] VALUES = values();

        private final int intervalTicks;

        Mode(int intervalTicks) {
            this.intervalTicks = intervalTicks;
        }

        /** Returns the minimum interval between updates, or zero when lighting is off. */
        public int intervalTicks() {
            return intervalTicks;
        }
    }

    public enum ExplosiveMode {
        OFF, SIMPLE, FANCY;

        /**
         * Shared declaration-order values; callers must not modify this array.
         */
        public static final ExplosiveMode[] VALUES = values();
    }

    public Mode mode = Mode.REALTIME;
    public boolean enableWithShaders;
    public boolean entitiesLightSource = true;
    public boolean selfLightSource = true;
    public boolean blockEntitiesLightSource = true;
    public boolean waterSensitiveCheck = true;
    public ExplosiveMode creeperLightingMode = ExplosiveMode.FANCY;
    public ExplosiveMode tntLightingMode = ExplosiveMode.FANCY;
    public boolean adaptiveTicking = true;
    public boolean frustumCulling = true;
    public int slowDistance = 32;
    public int slowerDistance = 64;
    public int backgroundDistance = 128;
    public int maxWaitTicks = 100;

    private final Configuration config;
    private Set<String> disabledEntityTypes;
    private Set<Class<? extends Entity>> disabledEntityClasses;

    DynamicLightsSettings(Configuration config) {
        this.config = config;
        // Forge creates missing properties on read, so detect legacy settings first.
        boolean legacyConfig = config.hasKey(Configuration.CATEGORY_GENERAL, "dynamicLightsMode")
                && !config.hasKey(Configuration.CATEGORY_GENERAL, "enableWithShaders");
        mode = Mode.valueOf(property("dynamicLightsMode", mode.name(), Property.Type.STRING).getString());
        enableWithShaders = readBoolean("enableWithShaders", legacyConfig);
        entitiesLightSource = readBoolean("entitiesLightSource", entitiesLightSource);
        disabledEntityTypes = Set.copyOf(Arrays.asList(disabledEntityTypesProperty().getStringList()));
        for (String id : disabledEntityTypes) {
            if (id.indexOf(':') <= 0 || id.endsWith(":")) {
                LOGGER.warn("Invalid disabled entity ID '{}' in {}, expected modid:name", id, config.getConfigFile());
            }
        }
        selfLightSource = readBoolean("selfLightSource", selfLightSource);
        blockEntitiesLightSource = readBoolean("blockEntitiesLightSource", blockEntitiesLightSource);
        waterSensitiveCheck = readBoolean("waterSensitiveCheck", waterSensitiveCheck);
        creeperLightingMode = ExplosiveMode.valueOf(property("creeperLightingMode", creeperLightingMode.name(), Property.Type.STRING).getString());
        tntLightingMode = ExplosiveMode.valueOf(property("tntLightingMode", tntLightingMode.name(), Property.Type.STRING).getString());
        adaptiveTicking = readBoolean("adaptiveTicking", adaptiveTicking);
        frustumCulling = readBoolean("frustumCulling", frustumCulling);
        slowDistance = readPositiveInt("slowDistance", slowDistance);
        slowerDistance = readPositiveInt("slowerDistance", slowerDistance);
        backgroundDistance = readPositiveInt("backgroundDistance", backgroundDistance);
        maxWaitTicks = readPositiveInt("maxWaitTicks", maxWaitTicks);
    }

    public static DynamicLightsSettings load(File file) {
        try {
            return new DynamicLightsSettings(new Configuration(file));
        } catch (RuntimeException e) {
            LOGGER.error("Failed to load dynamic lights settings from {}", file, e);
            throw e;
        }
    }

    /** Includes IDs from absent mods so editing other entries preserves them. */
    public Set<String> disabledEntityTypes() {
        return disabledEntityTypes;
    }

    /** Forge silently skips writes to read-only configuration files. */
    public boolean canSave() {
        File file = config.getConfigFile();
        if (file != null && file.getAbsoluteFile().getParentFile().canWrite()
                && (!file.exists() || file.isFile() && file.canWrite())) {
            return true;
        }
        LOGGER.error("Cannot write dynamic lights settings to {}", file);
        return false;
    }

    /** Replaces the complete set of disabled Forge entity IDs. */
    public void setDisabledEntityTypes(Set<String> ids) {
        disabledEntityTypes = Set.copyOf(ids);
        disabledEntityClasses = null;
    }

    boolean isEntityTypeDisabled(Class<? extends Entity> type) {
        if (disabledEntityTypes.isEmpty()) {
            return false;
        }
        if (disabledEntityClasses == null) {
            disabledEntityClasses = resolveDisabledEntityClasses();
        }
        return disabledEntityClasses.contains(type);
    }

    // Resolve on first use because mods can register entities after the settings load.
    private Set<Class<? extends Entity>> resolveDisabledEntityClasses() {
        Set<Class<? extends Entity>> classes = new HashSet<>();
        for (var entry : GameData.getEntityClassMap().values()) {
            if (disabledEntityTypes.contains(entry.getRegistryName().toString())) {
                classes.add(entry.getEntityClass());
            }
        }
        return classes;
    }

    /** Saves the known settings while retaining unrecognized Forge properties and categories. */
    public void save() {
        writeProperties();
        config.save();
    }

    void writeProperties() {
        property("dynamicLightsMode", mode.name(), Property.Type.STRING).set(mode.name());
        writeBoolean("enableWithShaders", enableWithShaders);
        writeBoolean("entitiesLightSource", entitiesLightSource);
        disabledEntityTypesProperty().set(disabledEntityTypes.stream().sorted().toArray(String[]::new));
        writeBoolean("selfLightSource", selfLightSource);
        writeBoolean("blockEntitiesLightSource", blockEntitiesLightSource);
        writeBoolean("waterSensitiveCheck", waterSensitiveCheck);
        property("creeperLightingMode", creeperLightingMode.name(), Property.Type.STRING).set(creeperLightingMode.name());
        property("tntLightingMode", tntLightingMode.name(), Property.Type.STRING).set(tntLightingMode.name());
        writeBoolean("adaptiveTicking", adaptiveTicking);
        writeBoolean("frustumCulling", frustumCulling);
        writePositiveInt("slowDistance", slowDistance);
        writePositiveInt("slowerDistance", slowerDistance);
        writePositiveInt("backgroundDistance", backgroundDistance);
        writePositiveInt("maxWaitTicks", maxWaitTicks);
    }

    private Property disabledEntityTypesProperty() {
        return config.get(Configuration.CATEGORY_GENERAL, "disabledEntityTypes", new String[0]);
    }

    private boolean readBoolean(String key, boolean defaultValue) {
        Property property = property(key, Boolean.toString(defaultValue), Property.Type.BOOLEAN);
        if (!property.isBooleanValue()) {
            throw new IllegalArgumentException("Invalid boolean for " + key + ": " + property.getString());
        }
        return property.getBoolean();
    }

    private int readPositiveInt(String key, int defaultValue) {
        Property property = property(key, Integer.toString(defaultValue), Property.Type.INTEGER);
        int value = Integer.parseInt(property.getString());
        requirePositive(key, value);
        return value;
    }

    private void writeBoolean(String key, boolean value) {
        property(key, Boolean.toString(value), Property.Type.BOOLEAN).set(value);
    }

    private void writePositiveInt(String key, int value) {
        requirePositive(key, value);
        property(key, Integer.toString(value), Property.Type.INTEGER).set(value);
    }

    private static void requirePositive(String key, int value) {
        if (value <= 0) {
            throw new IllegalArgumentException(key + " must be positive: " + value);
        }
    }

    private Property property(String key, String defaultValue, Property.Type type) {
        return config.get(Configuration.CATEGORY_GENERAL, key, defaultValue, null, type);
    }
}
