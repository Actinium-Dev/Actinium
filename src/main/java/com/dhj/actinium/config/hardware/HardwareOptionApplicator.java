package com.dhj.actinium.config.hardware;

import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;

import java.util.List;

/**
 * Applies a {@link ResolvedHardwarePreset} to in-memory {@link SodiumGameOptions} and installs its
 * driver quirk overrides into GLSM without modifying persisted user configuration files.
 */
public interface HardwareOptionApplicator {
    /**
     * Applies option and quirk overrides from {@code preset} to {@code options} in memory.
     *
     * @return ordered list of option keys that changed in {@code options}
     */
    List<String> apply(SodiumGameOptions options, ResolvedHardwarePreset preset);
}
