package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.config.SystemProperties;

/** Backend settings captured before window creation and shader prewarming. */
public final class BackendOptions {

    public static final int DEFAULT_METAL_VERSION = 23;

    private static boolean configSdlGpu;
    private static String configDriver = "";
    private static MacVulkanDriver.Driver configMacVulkanDriver;
    private static int configGlVersion;
    private static boolean configPrecisePosition = true;
    private static int configMetalVersion = DEFAULT_METAL_VERSION;

    private BackendOptions() {}

    public static void latch(boolean sdlGpu, String driver, int glVersion) {
        latch(sdlGpu, driver, glVersion, true);
    }

    public static void latch(boolean sdlGpu, String driver, int glVersion, boolean precisePosition) {
        latch(sdlGpu, driver, null, glVersion, precisePosition);
    }

    public static void latch(boolean sdlGpu, String driver, MacVulkanDriver.Driver macVulkanDriver, int glVersion, boolean precisePosition) {
        latch(sdlGpu, driver, macVulkanDriver, glVersion, precisePosition, configMetalVersion);
    }

    public static void latch(boolean sdlGpu, String driver, MacVulkanDriver.Driver macVulkanDriver, int glVersion,
                             boolean precisePosition, int metalVersion) {
        if (!supportsMetalVersion(metalVersion)) {
            throw new IllegalArgumentException("Unsupported Metal shader language version: " + metalVersion);
        }
        configSdlGpu = sdlGpu;
        configDriver = driver;
        configMacVulkanDriver = macVulkanDriver;
        configGlVersion = glVersion;
        configPrecisePosition = precisePosition;
        configMetalVersion = metalVersion;
    }

    public static boolean sdlGpuRequested() {
        return SystemProperties.SDL_GPU_OVERRIDE != null ? SystemProperties.SDL_GPU_OVERRIDE : configSdlGpu;
    }

    public static String sdlGpuDriver() {
        return sdlGpuDriver(configDriver);
    }

    public static String sdlGpuDriver(String driver) {
        return SystemProperties.SDL_GPU_DRIVER_OVERRIDE != null ? SystemProperties.SDL_GPU_DRIVER_OVERRIDE : driver;
    }

    public static boolean configSdlGpu() {
        return configSdlGpu;
    }

    public static String configDriver() {
        return configDriver;
    }

    public static MacVulkanDriver.Driver configMacVulkanDriver() {
        return configMacVulkanDriver;
    }

    public static int configGlVersion() {
        return configGlVersion;
    }

    public static boolean precisePosition() {
        return configPrecisePosition;
    }

    public static int metalVersion() {
        return configMetalVersion;
    }

    public static boolean supportsMetalVersion(int version) {
        return version == 22 || version == 23;
    }
}
