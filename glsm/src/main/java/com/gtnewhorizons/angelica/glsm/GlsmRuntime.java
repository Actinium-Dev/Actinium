package com.gtnewhorizons.angelica.glsm;

/**
 * Tracks whether GLStateManager has finished static initialization on a live GL context. Kept free of GL static
 * fields so worker threads can check it before touching GLStateManager, whose class initializer issues GL queries.
 */
public final class GlsmRuntime {
    private static volatile boolean stateManagerInitialized;

    private GlsmRuntime() {}

    public static boolean isStateManagerInitialized() {
        return stateManagerInitialized;
    }

    static void markStateManagerInitialized() {
        stateManagerInitialized = true;
    }
}
