package com.dhj.actinium.config;

public final class ActiniumConfig {
    public static boolean enableIris = true;
    public static boolean enableCeleritas = true;
    public static boolean enableThreadedChunkBuilding = true;
    public static int chunkBuilderThreadCount = 0;
    public static boolean useVanillaChunkTracking = false;
    public static boolean disableF3Additions = false;
    public static boolean speedupAnimations = false;
    public static boolean useTotalWorldTime = false;
    public static boolean enableHardcodedCustomUniforms = false;
    public static boolean defineIsIris = true;
    public static int itemRendererCacheSize = 512;
    /** Threads the GLSM worker pool may use. Zero sizes the pool from the core count. */
    public static int workerThreadCount = 0;

    private ActiniumConfig() {
    }
}
