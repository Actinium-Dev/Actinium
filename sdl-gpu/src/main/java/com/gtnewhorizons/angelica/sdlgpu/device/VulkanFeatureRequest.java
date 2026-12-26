package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.lwjgl.sdl.SDL_GPUVulkanOptions;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;

import java.nio.IntBuffer;

/** SDL accepts a VkPhysicalDeviceFeatures pointer even on hosts that only ship the SDL bindings. */
final class VulkanFeatureRequest {
    private static final boolean HAS_BINDINGS = VulkanFeatureRequest.class.getResource("/org/lwjgl/vulkan/VkPhysicalDeviceFeatures.class") != null;

    private VulkanFeatureRequest() {}

    static SDL_GPUVulkanOptions create(MemoryStack stack) {
        return HAS_BINDINGS ? Lwjgl.create(stack) : withoutBindings(stack);
    }

    // Vulkan 1.0 defines VkPhysicalDeviceFeatures as 55 consecutive VkBool32 fields.
    static SDL_GPUVulkanOptions withoutBindings(MemoryStack stack) {
        final IntBuffer features = stack.callocInt(55);
        features.put(25, 1); // vertexPipelineStoresAndAtomics
        features.put(26, 1); // fragmentStoresAndAtomics
        features.put(32, 1); // shaderStorageImageWriteWithoutFormat
        return SDL_GPUVulkanOptions.calloc(stack)
            .vulkan_api_version(1 << 22)
            .vulkan_10_physical_device_features(MemoryUtilities.memAddress(features));
    }

    // Keep optional Vulkan classes out of the verifier's path on a standard SDL installation.
    private static final class Lwjgl {
        static SDL_GPUVulkanOptions create(MemoryStack stack) {
            final VkPhysicalDeviceFeatures features = VkPhysicalDeviceFeatures.calloc(stack)
                .vertexPipelineStoresAndAtomics(true)
                .fragmentStoresAndAtomics(true)
                .shaderStorageImageWriteWithoutFormat(true);
            return SDL_GPUVulkanOptions.calloc(stack)
                .vulkan_api_version(VK10.VK_API_VERSION_1_0)
                .vulkan_10_physical_device_features(features.address());
        }
    }
}
