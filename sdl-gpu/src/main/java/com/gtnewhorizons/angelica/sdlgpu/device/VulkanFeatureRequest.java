package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.lwjgl.sdl.SDL_GPUVulkanOptions;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Pointer;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceShaderDrawParametersFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;

import java.nio.IntBuffer;

/** SDL accepts a VkPhysicalDeviceFeatures pointer even on hosts that only ship the SDL bindings. */
final class VulkanFeatureRequest {
    private static final boolean HAS_BINDINGS = VulkanFeatureRequest.class.getResource("/org/lwjgl/vulkan/VkPhysicalDeviceVulkan13Features.class") != null;

    private VulkanFeatureRequest() {}

    static SDL_GPUVulkanOptions create(MemoryStack stack, Device.Attempt attempt) {
        return HAS_BINDINGS ? Lwjgl.create(stack, attempt) : withoutBindings(stack, attempt);
    }

    static SDL_GPUVulkanOptions withoutBindings(MemoryStack stack, Device.Attempt attempt) {
        int minor = attempt.zeroInitializeWorkgroupMemory() ? 3 : attempt.shaderDrawParameters() ? 1 : 0;
        final SDL_GPUVulkanOptions options = SDL_GPUVulkanOptions.calloc(stack).vulkan_api_version((1 << 22) | (minor << 12));
        if (attempt.storageWrites() || attempt.multiDrawIndirect()) {
            // Vulkan 1.0 defines VkPhysicalDeviceFeatures as 55 consecutive VkBool32 fields.
            final IntBuffer features = stack.callocInt(55);
            if (attempt.multiDrawIndirect()) {
                features.put(9, 1);  // multiDrawIndirect
                features.put(10, 1); // drawIndirectFirstInstance
            }
            if (attempt.storageWrites()) {
                features.put(25, 1); // vertexPipelineStoresAndAtomics
                features.put(26, 1); // fragmentStoresAndAtomics
                features.put(32, 1); // shaderStorageImageWriteWithoutFormat
            }
            options.vulkan_10_physical_device_features(MemoryUtilities.memAddress(features));
        }
        if (attempt.shaderDrawParameters()) {
            // VkPhysicalDeviceShaderDrawParametersFeatures has an aligned pNext between sType and VkBool32.
            final long features = stack.ncalloc(Pointer.POINTER_SIZE, 3, Pointer.POINTER_SIZE);
            MemoryUtilities.memPutInt(features, 1000063000);
            MemoryUtilities.memPutInt(features + 2L * Pointer.POINTER_SIZE, 1);
            options.feature_list(features);
        }
        if (attempt.zeroInitializeWorkgroupMemory()) {
            // VkPhysicalDeviceVulkan13Features has fifteen VkBool32 fields after sType and pNext.
            int header = 2 * Pointer.POINTER_SIZE;
            long features = stack.ncalloc(Pointer.POINTER_SIZE, 1, header + 16 * Integer.BYTES);
            MemoryUtilities.memPutInt(features, 53);
            MemoryUtilities.memPutAddress(features + Pointer.POINTER_SIZE, options.feature_list());
            MemoryUtilities.memPutInt(features + header + 11 * Integer.BYTES, 1);
            options.feature_list(features);
        }
        return options;
    }

    // Keep optional Vulkan classes out of the verifier's path on a standard SDL installation.
    private static final class Lwjgl {
        static SDL_GPUVulkanOptions create(MemoryStack stack, Device.Attempt attempt) {
            int version = attempt.zeroInitializeWorkgroupMemory() ? VK13.VK_API_VERSION_1_3
                : attempt.shaderDrawParameters() ? VK11.VK_API_VERSION_1_1 : VK10.VK_API_VERSION_1_0;
            final SDL_GPUVulkanOptions options = SDL_GPUVulkanOptions.calloc(stack).vulkan_api_version(version);
            if (attempt.storageWrites() || attempt.multiDrawIndirect()) {
                final VkPhysicalDeviceFeatures features = VkPhysicalDeviceFeatures.calloc(stack)
                    .multiDrawIndirect(attempt.multiDrawIndirect())
                    .drawIndirectFirstInstance(attempt.multiDrawIndirect())
                    .vertexPipelineStoresAndAtomics(attempt.storageWrites())
                    .fragmentStoresAndAtomics(attempt.storageWrites())
                    .shaderStorageImageWriteWithoutFormat(attempt.storageWrites());
                options.vulkan_10_physical_device_features(features.address());
            }
            if (attempt.shaderDrawParameters()) {
                options.feature_list(VkPhysicalDeviceShaderDrawParametersFeatures.calloc(stack)
                    .sType$Default().shaderDrawParameters(true).address());
            }
            if (attempt.zeroInitializeWorkgroupMemory()) {
                options.feature_list(VkPhysicalDeviceVulkan13Features.calloc(stack)
                    .sType$Default().shaderZeroInitializeWorkgroupMemory(true).pNext(options.feature_list()).address());
            }
            return options;
        }
    }
}
