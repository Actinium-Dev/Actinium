package com.gtnewhorizons.angelica.vulkan.window;

import org.apache.logging.log4j.LogManager;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.Version;
import org.lwjgl.system.Library;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.vulkan.VK10;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validates the optional addon without initializing Vulkan or loading VMA natives. */
public final class VulkanBindings {
    private static final String PROPERTIES = "/META-INF/actinium-lwjgl-vulkan.properties";
    private static final String BINDINGS_VERSION_KEY = "lwjgl.bindings.version";
    private static final Pattern VERSION = Pattern.compile("^\\d+\\.\\d+\\.\\d+");

    private VulkanBindings() {}

    public static @Nullable String problem() {
        try {
            if (VK10.class.getClassLoader() != Library.class.getClassLoader()
                    || Vma.class.getClassLoader() != Library.class.getClassLoader()) {
                return "Actinium Vulkan bindings and LWJGL must be loaded by the same class loader";
            }
            try (InputStream in = VK10.class.getResourceAsStream(PROPERTIES)) {
                Properties props = new Properties();
                if (in != null) props.load(in);
                return versionProblem(props.getProperty(BINDINGS_VERSION_KEY), Version.getVersion());
            }
        } catch (IOException | IllegalArgumentException | LinkageError error) {
            LogManager.getLogger("Actinium/Vulkan").warn("Could not load the Vulkan addon", error);
            return "Could not load actinium-lwjgl-vulkan: " + error;
        }
    }

    static @Nullable String versionProblem(@Nullable String bindings, String runtime) {
        if (bindings == null) return "Install actinium-lwjgl-vulkan in the mods folder";
        Matcher expected = VERSION.matcher(bindings.trim());
        Matcher actual = VERSION.matcher(runtime.trim());
        if (expected.find() && actual.find() && expected.group().equals(actual.group())) return null;
        return "The game uses LWJGL " + runtime + ", but actinium-lwjgl-vulkan requires " + bindings;
    }
}
