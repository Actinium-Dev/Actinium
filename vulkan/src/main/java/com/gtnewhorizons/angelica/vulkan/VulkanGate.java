package com.gtnewhorizons.angelica.vulkan;

import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;
import com.gtnewhorizons.angelica.vulkan.window.VulkanBindings;
import com.gtnewhorizons.angelica.vulkan.window.VulkanStart;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;

/** Keeps optional Vulkan and VMA classes out of the default renderer's startup path. */
public final class VulkanGate {
    private static final Logger LOG = LogManager.getLogger("Actinium/Vulkan");
    private static final String MISSING_REQUIREMENT = findMissing();
    private static volatile VulkanStart start;
    private static String deviceProblem;

    private VulkanGate() {}

    private static String findMissing() {
        Check missing = DependencyVerifier.firstMissing(VulkanGate.class, List.of(
            new Check("/net/minecraftforge/client/render/RenderBackendSelection.class", "Outlands render backend API is missing"),
            new Check("/org/lwjgl/opengl/DisplayEvents.class", "Window lifecycle callbacks are missing"),
            new Check("/org/lwjgl/opengl/GLCapabilitiesOverride.class", "Outlands capability override API is missing"),
            new Check("/org/lwjgl/MainThread.class", "Main-thread API is missing"),
            new Check("/org/lwjgl/sdl/SDLVulkan.class", "LWJGL SDL Vulkan bindings are missing"),
            new Check("/org/lwjgl/vulkan/VK10.class", "Install actinium-lwjgl-vulkan in the mods folder"),
            new Check("/org/lwjgl/util/vma/Vma.class", "VMA bindings are missing from actinium-lwjgl-vulkan"),
            new Check("/org/lwjgl/util/shaderc/Shaderc.class", "LWJGL shaderc bindings are missing"),
            new Check("/org/lwjgl/util/spvc/Spvc.class", "LWJGL SPIRV-Cross bindings are missing")));
        return missing != null ? missing.errorMessage() : VulkanBindings.problem();
    }

    public static String problem() {
        return MISSING_REQUIREMENT != null ? MISSING_REQUIREMENT : deviceProblem;
    }

    public static boolean isAvailable() {
        return MISSING_REQUIREMENT == null;
    }

    public static boolean registerBackend() {
        if (!isAvailable()) {
            BackendStartGuard.VULKAN.disarm();
            return false;
        }
        try {
            VulkanStart candidate = new VulkanStart();
            if (!candidate.probe()) {
                deviceProblem = candidate.problem();
                return false;
            }
            candidate.register();
            start = candidate;
            return true;
        } catch (LinkageError error) {
            BackendStartGuard.VULKAN.disarm();
            deviceProblem = error.toString();
            LOG.error("Could not load the Vulkan backend", error);
            return false;
        }
    }

    public static boolean isActive() {
        return start != null && start.isActive();
    }

    public static boolean isSelected() {
        return start != null && start.isSelected();
    }

    public static void cancelStart() {
        if (start != null) start.cancelStart();
    }

    /** A failure before RenderBackend.init leaves Outlands with no backend to close. */
    public static void onCreationFailure(Throwable failure) {
        if (start == null) return;
        try {
            start.close();
        } catch (RuntimeException | Error cleanup) {
            failure.addSuppressed(cleanup);
        }
    }
}
