package com.dhj.actinium.config.hardware;

import java.nio.file.Path;
import java.util.List;

/**
 * Loads and merges the unified hardware profile manifest across the built-in resource and the
 * SYSTEM, PACK, and USER layers of {@code actinium-hardware.json5}.
 */
public interface HardwareProfileCatalog {
    /** Loads merged hardware profiles from the default Minecraft and system configuration directories. */
    List<HardwareProfile> load();

    /** Loads merged hardware profiles using explicit config and system config directories. */
    List<HardwareProfile> load(Path configDir, Path systemConfigDir);
}
