package com.dhj.actinium.render.terrain;

import com.dhj.actinium.config.hardware.HardwarePresetBootstrap;
import com.dhj.actinium.config.hardware.HardwareProfile;
import com.dhj.actinium.config.hardware.HardwareProfileCatalogImpl;
import com.dhj.actinium.config.hardware.HardwareProfileMatcherImpl;
import com.dhj.actinium.config.hardware.ResolvedHardwarePreset;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import dhj.embeddedt.embeddium.impl.render.culling.MultiDrawModeResolver;
import dhj.embeddedt.embeddium.impl.runtime.EmbeddiumRuntimeOptions;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Paths;
import java.util.List;

/**
 * Applies hardware presets and terrain settings in memory after the client has a current graphics context.
 */
public final class GpuCullingSettings {
    private static final Logger LOGGER = LogManager.getLogger(GpuCullingSettings.class);

    private GpuCullingSettings() {
    }

    /** Discovers hardware, applies unified presets, and clamps unsupported terrain settings in memory. */
    public static void initialize(SodiumGameOptions options) {
        HardwarePresetBootstrap.initialize(options);
        initializeIndirectTerrainBufferReuse(options.advanced.reuseIndirectTerrainBuffers);
        boolean supportsIndirect = MultiDrawModeResolver.supportsMultiDrawIndirect();
        GpuCulling.Availability hardware = GpuCulling.hardwareAvailability();
        boolean changed = applyHardwareLimits(options, supportsIndirect, hardware == GpuCulling.Availability.AVAILABLE);
        apply(options);
        if (changed) {
            LOGGER.info("Adjusted terrain settings in memory: multidraw={}, culling={} (indirect supported={}, compute capability={})",
                    options.advanced.multiDrawMode, options.performance.gpuCullingMode, supportsIndirect, hardware);
        }
    }

    private static void initializeIndirectTerrainBufferReuse(boolean enabled) {
        if (enabled && HardwareDiscoveryBridge.isQuirkEnabled(HardwareQuirk.INTEL_INDIRECT_TERRAIN_BUFFER_NO_REUSE, false)) {
            HardwareSnapshot snapshot = HardwareDiscoveryBridge.snapshot();
            LOGGER.info("Disabled indirect terrain buffer reuse via hardware quirk on {} ({})",
                    snapshot != null ? snapshot.glRenderer() : "unknown",
                    snapshot != null ? snapshot.glVersion() : "unknown");
            enabled = false;
        }
        EmbeddiumRuntimeOptions.setReuseIndirectTerrainBuffers(enabled);
    }

    static boolean hasIntelIndirectTerrainBufferIssue(String renderer, String version) {
        if (renderer == null || version == null) {
            return false;
        }
        HardwareSnapshot snapshot = HardwareSnapshot.builder()
                .osFamily("windows")
                .backend("opengl")
                .glVendor("Intel")
                .glRenderer(renderer)
                .glVersion(version)
                .build();
        List<HardwareProfile> builtin = new HardwareProfileCatalogImpl()
                .load(Paths.get("__nonexistent_config__"), Paths.get("__nonexistent_system__"));
        ResolvedHardwarePreset preset = new HardwareProfileMatcherImpl().match(snapshot, builtin);
        return Boolean.TRUE.equals(preset.quirkOverride(HardwareQuirk.INTEL_INDIRECT_TERRAIN_BUFFER_NO_REUSE));
    }

    static boolean applyHardwareLimits(SodiumGameOptions options, boolean supportsIndirect, boolean supportsCompute) {
        MultiDrawMode draw = options.advanced.multiDrawMode;
        GpuCullingMode culling = options.performance.gpuCullingMode;
        if (draw == MultiDrawMode.INDIRECT) {
            options.advanced.multiDrawMode = MultiDrawModeResolver.defaultMode(supportsIndirect);
        }
        if (!supportsIndirect || !supportsCompute) {
            options.performance.gpuCullingMode = GpuCullingMode.CPU_ONLY;
        }
        return options.advanced.multiDrawMode != draw || options.performance.gpuCullingMode != culling;
    }

    /** Applies {@link SodiumGameOptions.PerformanceSettings#gpuCullingMode} to the active culler. */
    public static void apply(SodiumGameOptions options) {
        GpuCulling.setMode(options.performance.gpuCullingMode);
    }
}
