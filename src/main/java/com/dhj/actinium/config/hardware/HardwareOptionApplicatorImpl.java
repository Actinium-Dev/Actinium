package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Default {@link HardwareOptionApplicator} implementation. Non-forced option overrides apply only
 * when the target field still matches its shipped default; forced overrides apply unconditionally
 * in memory without writing back to {@code actinium-options.json}.
 */
public final class HardwareOptionApplicatorImpl implements HardwareOptionApplicator {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumHardwareConfig");

    @Override
    public List<String> apply(SodiumGameOptions options, ResolvedHardwarePreset preset) {
        if (preset == null) {
            HardwareDiscoveryBridge.setQuirkResolver(null);
            return Collections.emptyList();
        }
        HardwareDiscoveryBridge.setQuirkResolver(preset::quirkOverride);
        if (options == null || preset.options().isEmpty()) {
            return Collections.emptyList();
        }

        SodiumGameOptions defaults = SodiumGameOptions.defaults();
        List<String> appliedKeys = new ArrayList<>();
        for (Map.Entry<String, ResolvedHardwarePreset.OptionOverride> entry : preset.options().entrySet()) {
            String key = entry.getKey();
            ResolvedHardwarePreset.OptionOverride override = entry.getValue();
            if (applySingleOption(options, defaults, key, override)) {
                appliedKeys.add(key);
            }
        }
        return Collections.unmodifiableList(appliedKeys);
    }

    private static boolean applySingleOption(SodiumGameOptions options,
                                             SodiumGameOptions defaults,
                                             String key,
                                             ResolvedHardwarePreset.OptionOverride override) {
        boolean force = override.force();
        Object raw = override.value();
        switch (key) {
            case "advanced.multi_draw_mode": {
                MultiDrawMode parsed = parseEnum(raw, MultiDrawMode.class, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.multiDrawMode, defaults.advanced.multiDrawMode)) {
                    return false;
                }
                if (options.advanced.multiDrawMode == parsed) return false;
                options.advanced.multiDrawMode = parsed;
                return true;
            }
            case "advanced.reuse_indirect_terrain_buffers": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.reuseIndirectTerrainBuffers, defaults.advanced.reuseIndirectTerrainBuffers)) {
                    return false;
                }
                if (options.advanced.reuseIndirectTerrainBuffers == parsed) return false;
                options.advanced.reuseIndirectTerrainBuffers = parsed;
                return true;
            }
            case "advanced.allow_direct_memory_access": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.allowDirectMemoryAccess, defaults.advanced.allowDirectMemoryAccess)) {
                    return false;
                }
                if (options.advanced.allowDirectMemoryAccess == parsed) return false;
                options.advanced.allowDirectMemoryAccess = parsed;
                return true;
            }
            case "advanced.use_advanced_staging_buffers": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.useAdvancedStagingBuffers, defaults.advanced.useAdvancedStagingBuffers)) {
                    return false;
                }
                if (options.advanced.useAdvancedStagingBuffers == parsed) return false;
                options.advanced.useAdvancedStagingBuffers = parsed;
                return true;
            }
            case "advanced.enable_deferred_batching": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.enableDeferredBatching, defaults.advanced.enableDeferredBatching)) {
                    return false;
                }
                if (options.advanced.enableDeferredBatching == parsed) return false;
                options.advanced.enableDeferredBatching = parsed;
                return true;
            }
            case "advanced.use_model_renderer_batching": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.useModelRendererBatching, defaults.advanced.useModelRendererBatching)) {
                    return false;
                }
                if (options.advanced.useModelRendererBatching == parsed) return false;
                options.advanced.useModelRendererBatching = parsed;
                return true;
            }
            case "advanced.use_model_renderer_display_lists": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.useModelRendererDisplayLists, defaults.advanced.useModelRendererDisplayLists)) {
                    return false;
                }
                if (options.advanced.useModelRendererDisplayLists == parsed) return false;
                options.advanced.useModelRendererDisplayLists = parsed;
                return true;
            }
            case "advanced.use_fast_lit_item_rendering": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.useFastLitItemRendering, defaults.advanced.useFastLitItemRendering)) {
                    return false;
                }
                if (options.advanced.useFastLitItemRendering == parsed) return false;
                options.advanced.useFastLitItemRendering = parsed;
                return true;
            }
            case "advanced.use_fast_lit_item_display_lists": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.useFastLitItemDisplayLists, defaults.advanced.useFastLitItemDisplayLists)) {
                    return false;
                }
                if (options.advanced.useFastLitItemDisplayLists == parsed) return false;
                options.advanced.useFastLitItemDisplayLists = parsed;
                return true;
            }
            case "advanced.use_instanced_weather": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.useInstancedWeather, defaults.advanced.useInstancedWeather)) {
                    return false;
                }
                if (options.advanced.useInstancedWeather == parsed) return false;
                options.advanced.useInstancedWeather = parsed;
                return true;
            }
            case "advanced.cpu_render_ahead_limit": {
                Integer parsed = parseInteger(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.advanced.cpuRenderAheadLimit, defaults.advanced.cpuRenderAheadLimit)) {
                    return false;
                }
                if (options.advanced.cpuRenderAheadLimit == parsed) return false;
                options.advanced.cpuRenderAheadLimit = parsed;
                return true;
            }
            case "performance.gpu_culling_mode": {
                GpuCullingMode parsed = parseEnum(raw, GpuCullingMode.class, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.gpuCullingMode, defaults.performance.gpuCullingMode)) {
                    return false;
                }
                if (options.performance.gpuCullingMode == parsed) return false;
                options.performance.gpuCullingMode = parsed;
                return true;
            }
            case "performance.chunk_builder_threads": {
                Integer parsed = parseInteger(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.chunkBuilderThreads, defaults.performance.chunkBuilderThreads)) {
                    return false;
                }
                if (options.performance.chunkBuilderThreads == parsed) return false;
                options.performance.chunkBuilderThreads = parsed;
                return true;
            }
            case "performance.use_compact_vertex_format": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.useCompactVertexFormat, defaults.performance.useCompactVertexFormat)) {
                    return false;
                }
                if (options.performance.useCompactVertexFormat == parsed) return false;
                options.performance.useCompactVertexFormat = parsed;
                return true;
            }
            case "performance.use_no_error_gl_context": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.useNoErrorGLContext, defaults.performance.useNoErrorGLContext)) {
                    return false;
                }
                if (options.performance.useNoErrorGLContext == parsed) return false;
                options.performance.useNoErrorGLContext = parsed;
                return true;
            }
            case "performance.enable_entity_batching": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.enableEntityBatching, defaults.performance.enableEntityBatching)) {
                    return false;
                }
                if (options.performance.enableEntityBatching == parsed) return false;
                options.performance.enableEntityBatching = parsed;
                return true;
            }
            case "performance.enable_cube_instancing": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.enableCubeInstancing, defaults.performance.enableCubeInstancing)) {
                    return false;
                }
                if (options.performance.enableCubeInstancing == parsed) return false;
                options.performance.enableCubeInstancing = parsed;
                return true;
            }
            case "performance.enable_gpu_cube_data": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.enableGpuCubeData, defaults.performance.enableGpuCubeData)) {
                    return false;
                }
                if (options.performance.enableGpuCubeData == parsed) return false;
                options.performance.enableGpuCubeData = parsed;
                return true;
            }
            case "performance.enable_gpu_shadow_projection": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.enableGpuShadowProjection, defaults.performance.enableGpuShadowProjection)) {
                    return false;
                }
                if (options.performance.enableGpuShadowProjection == parsed) return false;
                options.performance.enableGpuShadowProjection = parsed;
                return true;
            }
            case "performance.enable_entity_texture_atlas": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.enableEntityTextureAtlas, defaults.performance.enableEntityTextureAtlas)) {
                    return false;
                }
                if (options.performance.enableEntityTextureAtlas == parsed) return false;
                options.performance.enableEntityTextureAtlas = parsed;
                return true;
            }
            case "performance.use_raster_occlusion_culling": {
                Boolean parsed = parseBoolean(raw, key, override.sourceProfileId());
                if (parsed == null || !shouldApply(force, options.performance.useRasterOcclusionCulling, defaults.performance.useRasterOcclusionCulling)) {
                    return false;
                }
                if (options.performance.useRasterOcclusionCulling == parsed) return false;
                options.performance.useRasterOcclusionCulling = parsed;
                return true;
            }
            default:
                LOGGER.warn("Ignoring unknown hardware preset option '{}' from profile '{}'",
                        key, override.sourceProfileId());
                return false;
        }
    }

    private static boolean shouldApply(boolean force, Object currentValue, Object defaultValue) {
        return force || Objects.equals(currentValue, defaultValue);
    }

    private static Boolean parseBoolean(Object raw, String key, String profileId) {
        if (raw instanceof Boolean) {
            return (Boolean) raw;
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if ("true".equalsIgnoreCase(s)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(s)) return Boolean.FALSE;
        }
        LOGGER.warn("Invalid boolean value '{}' for option '{}' in profile '{}'", raw, key, profileId);
        return null;
    }

    private static Integer parseInteger(Object raw, String key, String profileId) {
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        if (raw instanceof String) {
            try {
                return Integer.parseInt(((String) raw).trim());
            } catch (NumberFormatException ignored) {
                // Logged below.
            }
        }
        LOGGER.warn("Invalid integer value '{}' for option '{}' in profile '{}'", raw, key, profileId);
        return null;
    }

    private static <E extends Enum<E>> E parseEnum(Object raw, Class<E> enumType, String key, String profileId) {
        if (raw != null) {
            String name = raw.toString().trim().toUpperCase(Locale.ROOT);
            try {
                return Enum.valueOf(enumType, name);
            } catch (IllegalArgumentException ignored) {
                // Logged below.
            }
        }
        LOGGER.warn("Invalid {} value '{}' for option '{}' in profile '{}'",
                enumType.getSimpleName(), raw, key, profileId);
        return null;
    }
}
