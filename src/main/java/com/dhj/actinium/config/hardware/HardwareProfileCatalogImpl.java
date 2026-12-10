package com.dhj.actinium.config.hardware;

import cc.sirrus.modernconfig.api.ConfigFormat;
import cc.sirrus.modernconfig.api.ConfigLayer;
import cc.sirrus.modernconfig.core.ConfigBackend;
import cc.sirrus.modernconfig.core.ConfigPathResolver;
import cc.sirrus.modernconfig.internal.json5.Json5;
import cc.sirrus.modernconfig.internal.json5.Json5Array;
import cc.sirrus.modernconfig.internal.json5.Json5Element;
import cc.sirrus.modernconfig.internal.json5.Json5Object;
import cc.sirrus.modernconfig.internal.json5.Json5Primitive;
import cc.sirrus.modernconfig.internal.json5.config.Json5Options;
import com.dhj.actinium.config.ActiniumModernConfig;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Default {@link HardwareProfileCatalog} implementation. Reads the embedded default manifest
 * {@code META-INF/actinium/hardware-profiles.json5} and overlays SYSTEM, PACK, and USER single
 * files in order, merging entries by {@code id}.
 */
public final class HardwareProfileCatalogImpl implements HardwareProfileCatalog {
    public static final String BUILTIN_RESOURCE_PATH = "META-INF/actinium/hardware-profiles.json5";

    private static final Logger LOGGER = LogManager.getLogger("ActiniumHardwareConfig");
    private static final Json5 JSON5_PARSER = new Json5(Json5Options.builder()
            .parseComments()
            .trailingComma()
            .allowNaN()
            .allowInfinity()
            .build());

    private final String builtinResourcePath;

    public HardwareProfileCatalogImpl() {
        this(BUILTIN_RESOURCE_PATH);
    }

    public HardwareProfileCatalogImpl(String builtinResourcePath) {
        this.builtinResourcePath = builtinResourcePath;
    }

    @Override
    public List<HardwareProfile> load() {
        return load(ConfigPathResolver.resolveConfigDir(), ConfigPathResolver.resolveSystemConfigDir());
    }

    @Override
    public List<HardwareProfile> load(Path configDir, Path systemConfigDir) {
        Map<String, HardwareProfile> byId = new LinkedHashMap<>();

        Map<String, Object> builtinMap = readBuiltinManifest();
        if (builtinMap != null) {
            mergeManifestLayer(byId, builtinMap, "builtin:" + builtinResourcePath);
        }

        loadLayerFile(byId, ActiniumModernConfig.resolveHardwareProfilePath(ConfigLayer.SYSTEM, configDir, systemConfigDir), "SYSTEM");
        loadLayerFile(byId, ActiniumModernConfig.resolveHardwareProfilePath(ConfigLayer.PACK, configDir, systemConfigDir), "PACK");
        loadLayerFile(byId, ActiniumModernConfig.resolveHardwareProfilePath(ConfigLayer.USER, configDir, systemConfigDir), "USER");

        return Collections.unmodifiableList(new ArrayList<>(byId.values()));
    }

    private void loadLayerFile(Map<String, HardwareProfile> byId, Path path, String layerName) {
        if (path == null || !Files.isRegularFile(path)) {
            return;
        }
        try (ConfigBackend backend = ConfigBackend.create(path, ConfigFormat.AUTO, false)) {
            backend.load();
            mergeManifestLayer(byId, backend.toMap(), layerName + ":" + path);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to load {} hardware profile manifest from {}", layerName, path, e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readBuiltinManifest() {
        if (builtinResourcePath == null || builtinResourcePath.trim().isEmpty()) {
            return null;
        }
        ClassLoader loader = HardwareProfileCatalogImpl.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(builtinResourcePath)) {
            if (in == null) {
                LOGGER.warn("Built-in hardware profile manifest resource not found: {}", builtinResourcePath);
                return null;
            }
            String content = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
            if (content.isEmpty()) {
                return null;
            }
            Json5Element parsed = JSON5_PARSER.parse(content);
            if (parsed == null || !parsed.isJson5Object()) {
                LOGGER.error("Built-in hardware profile manifest {} root must be a JSON5 object", builtinResourcePath);
                return null;
            }
            return (Map<String, Object>) toJavaValue(parsed.getAsJson5Object());
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Failed to read built-in hardware profile manifest {}", builtinResourcePath, e);
            return null;
        }
    }

    private static void mergeManifestLayer(Map<String, HardwareProfile> byId, Map<String, Object> manifest, String sourceLabel) {
        if (manifest == null) {
            return;
        }
        Object rawProfiles = manifest.get("profiles");
        if (!(rawProfiles instanceof List<?>)) {
            return;
        }
        List<?> list = (List<?>) rawProfiles;
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if (!(item instanceof Map<?, ?>)) {
                LOGGER.warn("Ignoring non-object profile entry #{} in {}", i, sourceLabel);
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entry = (Map<String, Object>) item;
            String id = asString(entry.get("id"));
            if (id == null || id.trim().isEmpty()) {
                LOGGER.warn("Ignoring hardware profile entry #{} without id in {}", i, sourceLabel);
                continue;
            }
            id = id.trim();
            HardwareProfile existing = byId.get(id);
            try {
                HardwareProfile merged = existing == null
                        ? parseProfile(id, entry, sourceLabel)
                        : mergeProfile(existing, entry, sourceLabel);
                byId.put(id, merged);
            } catch (RuntimeException e) {
                LOGGER.error("Invalid hardware profile '{}' in {}: {}", id, sourceLabel, e.getMessage(), e);
            }
        }
    }

    private static HardwareProfile parseProfile(String id, Map<String, Object> map, String sourceLabel) {
        HardwareProfile.Builder builder = HardwareProfile.builder(id);
        applyProfileFields(builder, null, map, sourceLabel);
        return builder.build();
    }

    private static HardwareProfile mergeProfile(HardwareProfile base, Map<String, Object> overlay, String sourceLabel) {
        HardwareProfile.Builder builder = base.toBuilder();
        applyProfileFields(builder, base, overlay, sourceLabel);
        return builder.build();
    }

    @SuppressWarnings("unchecked")
    private static void applyProfileFields(HardwareProfile.Builder builder, HardwareProfile base,
                                           Map<String, Object> map, String sourceLabel) {
        if (map.containsKey("description")) {
            builder.description(asString(map.get("description")));
        }
        if (map.containsKey("enabled")) {
            Boolean enabled = asBoolean(map.get("enabled"));
            if (enabled != null) {
                builder.enabled(enabled);
            }
        }
        if (map.containsKey("priority")) {
            Integer priority = asInteger(map.get("priority"));
            if (priority != null) {
                builder.priority(priority);
            }
        }
        if (map.containsKey("force")) {
            Boolean force = asBoolean(map.get("force"));
            if (force != null) {
                builder.force(force);
            }
        }
        if (map.get("match") instanceof Map<?, ?>) {
            Map<String, Object> matchMap = (Map<String, Object>) map.get("match");
            HardwareMatchCriteria.Builder criteriaBuilder = base != null
                    ? base.match().toBuilder()
                    : HardwareMatchCriteria.builder();
            applyMatchFields(criteriaBuilder, matchMap);
            builder.match(criteriaBuilder.build());
        }
        if (map.get("options") instanceof Map<?, ?>) {
            Map<String, Object> optionsMap = (Map<String, Object>) map.get("options");
            for (Map.Entry<String, Object> opt : optionsMap.entrySet()) {
                builder.putOption(opt.getKey(), opt.getValue());
            }
        }
        if (map.get("quirks") instanceof Map<?, ?>) {
            Map<String, Object> quirksMap = (Map<String, Object>) map.get("quirks");
            Map<HardwareQuirk, Boolean> parsedQuirks = new EnumMap<>(HardwareQuirk.class);
            for (Map.Entry<String, Object> q : quirksMap.entrySet()) {
                HardwareQuirk quirk = HardwareQuirk.fromKey(q.getKey());
                if (quirk == null) {
                    LOGGER.warn("Unknown hardware quirk '{}' in {}", q.getKey(), sourceLabel);
                    continue;
                }
                Boolean flag = asBoolean(q.getValue());
                if (flag != null) {
                    parsedQuirks.put(quirk, flag);
                }
            }
            builder.quirks(parsedQuirks);
        }
    }

    private static void applyMatchFields(HardwareMatchCriteria.Builder builder, Map<String, Object> map) {
        if (map.containsKey("os")) builder.os(asString(map.get("os")));
        if (map.containsKey("arch")) builder.arch(asString(map.get("arch")));
        if (map.containsKey("backend")) builder.backend(asString(map.get("backend")));
        if (map.containsKey("vendor")) builder.vendor(asString(map.get("vendor")));
        if (map.containsKey("rendererExact")) builder.rendererExact(asString(map.get("rendererExact")));
        if (map.containsKey("rendererRegex")) builder.rendererRegex(asString(map.get("rendererRegex")));
        if (map.containsKey("versionRegex")) builder.versionRegex(asString(map.get("versionRegex")));
        if (map.containsKey("pojavRendererRegex")) builder.pojavRendererRegex(asString(map.get("pojavRendererRegex")));
        if (map.containsKey("minGlVersion")) builder.minGlVersion(asInteger(map.get("minGlVersion")));
        if (map.containsKey("maxGlVersion")) builder.maxGlVersion(asInteger(map.get("maxGlVersion")));
        if (map.containsKey("gles")) builder.gles(asBoolean(map.get("gles")));
        if (map.containsKey("ltw")) builder.ltw(asBoolean(map.get("ltw")));
        if (map.containsKey("mobileGlues")) builder.mobileGlues(asBoolean(map.get("mobileGlues")));
        if (map.containsKey("supportsMultiDrawIndirect")) {
            builder.supportsMultiDrawIndirect(asBoolean(map.get("supportsMultiDrawIndirect")));
        }
        if (map.containsKey("supportsCompute")) {
            builder.supportsCompute(asBoolean(map.get("supportsCompute")));
        }
    }

    private static Object toJavaValue(Json5Element element) {
        if (element == null || element.isJson5Null()) {
            return null;
        }
        if (element.isJson5Object()) {
            Map<String, Object> map = new LinkedHashMap<>();
            Json5Object obj = element.getAsJson5Object();
            for (Map.Entry<String, Json5Element> entry : obj.entrySet()) {
                map.put(entry.getKey(), toJavaValue(entry.getValue()));
            }
            return map;
        }
        if (element.isJson5Array()) {
            List<Object> list = new ArrayList<>();
            Json5Array array = element.getAsJson5Array();
            for (Json5Element child : array) {
                list.add(toJavaValue(child));
            }
            return list;
        }
        if (element.isJson5Primitive()) {
            Json5Primitive primitive = element.getAsJson5Primitive();
            if (primitive.isBoolean()) return primitive.getAsBoolean();
            if (primitive.isNumber()) return primitive.getAsNumber();
            if (primitive.isString()) return primitive.getAsString();
        }
        return element.toString();
    }

    private static String asString(Object value) {
        return value == null ? null : value.toString();
    }

    private static Boolean asBoolean(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof String) {
            String s = ((String) value).trim();
            if ("true".equalsIgnoreCase(s)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(s)) return Boolean.FALSE;
        }
        return null;
    }

    private static Integer asInteger(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof String) {
            try {
                return Integer.parseInt(((String) value).trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
