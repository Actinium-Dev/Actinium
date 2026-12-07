package com.gtnewhorizons.angelica.glsm.hardware;

/**
 * Cross-module bridge in GLSM holding the discovered {@link HardwareSnapshot} and the active
 * {@link HardwareQuirkResolver} injected by Actinium after loading {@code actinium-hardware.json5}.
 */
public final class HardwareDiscoveryBridge {
    private static volatile HardwareSnapshot snapshot;
    private static volatile HardwareQuirkResolver quirkResolver;

    private HardwareDiscoveryBridge() {
    }

    /** Returns the latest discovered {@link HardwareSnapshot}, or {@code null} before GL initialization. */
    public static HardwareSnapshot snapshot() {
        return snapshot;
    }

    /** Publishes the discovered {@link HardwareSnapshot} for consumers across GLSM and higher modules. */
    public static void setSnapshot(HardwareSnapshot newSnapshot) {
        snapshot = newSnapshot;
    }

    /** Installs the active {@link HardwareQuirkResolver} backed by the unified hardware profile table. */
    public static void setQuirkResolver(HardwareQuirkResolver resolver) {
        quirkResolver = resolver;
    }

    /**
     * Evaluates whether {@code quirk} is active. An explicit override from the installed
     * {@link HardwareQuirkResolver} takes precedence over {@code defaultValue}.
     */
    public static boolean isQuirkEnabled(HardwareQuirk quirk, boolean defaultValue) {
        HardwareQuirkResolver resolver = quirkResolver;
        if (resolver != null && quirk != null) {
            Boolean override = resolver.resolveQuirk(quirk);
            if (override != null) {
                return override;
            }
        }
        return defaultValue;
    }

    /** Clears bridge state; intended for isolated unit tests. */
    public static void resetForTesting() {
        snapshot = null;
        quirkResolver = null;
    }
}
