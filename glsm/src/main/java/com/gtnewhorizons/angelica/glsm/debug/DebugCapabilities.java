package com.gtnewhorizons.angelica.glsm.debug;

/** Publishes the installed artifact's diagnostic capability to library modules. */
public final class DebugCapabilities {
    private static volatile boolean available;

    private DebugCapabilities() {}

    /** Called by the variant entry before startup options are applied. */
    public static void install(boolean debugArtifact) {
        available = debugArtifact;
    }

    /** Ordinary artifacts always return false regardless of saved diagnostic choices. */
    public static boolean isAvailable() {
        return available;
    }
}
