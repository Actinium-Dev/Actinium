package com.gtnewhorizons.angelica.config;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import net.minecraft.launchwrapper.Launch;


/**
 * JVM properties that switch GLSM away from its default behaviour. These are read before the
 * game window exists, so the class only wraps {@link Boolean#getBoolean} and friends; anything
 * that needs the game configuration belongs in the option screens instead.
 */
public final class SystemProperties {

    private SystemProperties() {}

    /**
     * Forces the streaming vertex path onto the orphan pattern. Set to {@code true} to rule the
     * persistent ring out when diagnosing driver behaviour.
     */
    public static final boolean FORCE_ORPHAN_STREAMING = Boolean.getBoolean("angelica.debug.forceOrphanStreaming");

    /** Identifies the OpenGL version override in startup diagnostics and video settings. */
    public static final String KEY_GL_PROFILE = "angelica.glProfile";

    /** Use {@code major.minor} for a desktop core profile or {@code es} for OpenGL ES 3.2. */
    public static final String GL_PROFILE = System.getProperty(KEY_GL_PROFILE, "");

    /** Identifies the backend override in early window selection and video settings. */
    public static final String KEY_USE_SDL_GPU = "angelica.sdlgpu.enable";

    /**
     * Forces the SDL GPU render backend on or off, overriding the configuration value. Null when
     * unset, so the configuration value decides.
     */
    public static final Boolean SDL_GPU_OVERRIDE = parseBooleanOverride(KEY_USE_SDL_GPU);

    /** Overrides backend selection before the first window is created. */
    public static final String KEY_USE_VULKAN = "angelica.vulkan.enable";
    public static final Boolean VULKAN_OVERRIDE = parseBooleanOverride(KEY_USE_VULKAN);
    public static final String VULKAN_DEVICE = System.getProperty("angelica.vulkan.device", "");
    public static final boolean VULKAN_ALLOW_CPU_DEVICE = Boolean.getBoolean("angelica.vulkan.allowCpuDevice");
    public static final String VULKAN_DISABLED_EXTENSIONS = System.getProperty("angelica.vulkan.disableExtension", "");

    /** Identifies the SDL GPU driver override in video settings. */
    public static final String KEY_SDL_GPU_DRIVER = "angelica.sdlgpu.driver";

    /** Overrides the SDL GPU driver chosen by the configuration value. Null when unset. */
    public static final String SDL_GPU_DRIVER_OVERRIDE = parseStringOverride(KEY_SDL_GPU_DRIVER);

    /** Existing LWJGL service override consumed by Actinium's embedded renderer. */
    public static final String KEY_CELERITAS_LWJGL_SERVICE = "actinium.lwjglService";

    /** LWJGL's native binding debug setting, also used when creating a GPU device. */
    public static final boolean LWJGL_DEBUG = Boolean.getBoolean("org.lwjgl.util.Debug");

    /** The Vulkan loader, ICD manifest and driver must share a directory on macOS. */
    public static final String MAC_VULKAN_DIR = System.getProperty("angelica.macvulkan.dir", "actinium/natives/macvulkan");

    /** Enables shader representations for an active manual resource capture. */
    public static boolean dumpShaders() { return RenderCaptures.accepts(CaptureEvidence.RESOURCES); }

    /** Reports the mapping environment supplied by the loader. */
    public static boolean isDeobf() {
        return Boolean.TRUE.equals(Launch.blackboard.get("fml.deobfuscatedEnvironment"));
    }

    /** Verbose renderer diagnostics: rejection logs and per-class batching counters stay in development. */
    public static boolean debugTooling() {
        return isDeobf();
    }

    private static Boolean parseBooleanOverride(String key) {
        final String raw = System.getProperty(key);
        return raw == null || raw.isEmpty() ? null : Boolean.parseBoolean(raw);
    }

    private static String parseStringOverride(String key) {
        final String raw = System.getProperty(key);
        return raw == null || raw.isEmpty() ? null : raw;
    }
}
