package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDL_GPUVulkanOptions;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanFeatureRequestTest {
    @Test
    void sdlReceivesTheSameFeatureMaskWithAndWithoutVulkanBindings() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SDL_GPUVulkanOptions options = VulkanFeatureRequest.create(stack);
            SDL_GPUVulkanOptions raw = VulkanFeatureRequest.withoutBindings(stack);
            VkPhysicalDeviceFeatures features = VkPhysicalDeviceFeatures.create(options.vulkan_10_physical_device_features());
            assertTrue(features.vertexPipelineStoresAndAtomics());
            assertTrue(features.fragmentStoresAndAtomics());
            assertTrue(features.shaderStorageImageWriteWithoutFormat());
            assertFalse(features.shaderClipDistance());
            assertEquals(VK10.VK_API_VERSION_1_0, options.vulkan_api_version());
            assertEquals(options.vulkan_api_version(), raw.vulkan_api_version());
            assertEquals(MemoryUtilities.memByteBuffer(features.address(), features.sizeof()),
                MemoryUtilities.memByteBuffer(raw.vulkan_10_physical_device_features(), features.sizeof()));
        }
    }
}
