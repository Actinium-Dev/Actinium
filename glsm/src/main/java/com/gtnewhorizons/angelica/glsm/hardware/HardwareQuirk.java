package com.gtnewhorizons.angelica.glsm.hardware;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Enumerates low-level driver and platform workarounds controlled by the unified hardware profile
 * configuration. Each entry maps a stable JSON5 key to a runtime gate in GLSM or Actinium.
 */
public enum HardwareQuirk {
    /** Forces a 1x1 RGBA texSubImage2D upload after null-pixel BGRA glTexImage2D on OpenLTW. */
    LTW_BGRA_TEXIMAGE_WORKAROUND("ltw_bgra_teximage_workaround"),
    /** Resynchronizes GL_BLEND during attribute stack pops on AMD OpenGL drivers. */
    AMD_POP_ATTRIB_BLEND_RESYNC("amd_pop_attrib_blend_resync"),
    /** Swaps Y and Z components in float GL_COLOR_INDEXES material writes on NVIDIA drivers. */
    NVIDIA_COLOR_INDEXES_YZ_SWAP("nvidia_color_indexes_yz_swap"),
    /** Disables indirect terrain command buffer reuse on affected Intel Iris Xe driver builds. */
    INTEL_INDIRECT_TERRAIN_BUFFER_NO_REUSE("intel_indirect_terrain_buffer_no_reuse");

    private static final Map<String, HardwareQuirk> BY_KEY = buildLookup();

    private final String configKey;

    HardwareQuirk(String configKey) {
        this.configKey = configKey;
    }

    /** Returns the canonical snake_case key used in {@code actinium-hardware.json5}. */
    public String configKey() {
        return configKey;
    }

    /** Resolves a quirk enum constant from its configuration key, or {@code null} if unknown. */
    public static HardwareQuirk fromKey(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        return BY_KEY.get(key.trim().toLowerCase(Locale.ROOT));
    }

    private static Map<String, HardwareQuirk> buildLookup() {
        Map<String, HardwareQuirk> map = new LinkedHashMap<>();
        for (HardwareQuirk quirk : values()) {
            map.put(quirk.configKey, quirk);
        }
        return Collections.unmodifiableMap(map);
    }
}
