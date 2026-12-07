package com.gtnewhorizons.angelica.glsm.hardware;

/**
 * Resolves whether a {@link HardwareQuirk} is explicitly overridden by the active unified hardware
 * configuration. Implemented by the host mod and injected into {@link HardwareDiscoveryBridge}.
 */
@FunctionalInterface
public interface HardwareQuirkResolver {
    /**
     * Returns {@link Boolean#TRUE} or {@link Boolean#FALSE} when the hardware profile configuration
     * explicitly sets {@code quirk}, or {@code null} to let the caller use its detected default.
     */
    Boolean resolveQuirk(HardwareQuirk quirk);
}
