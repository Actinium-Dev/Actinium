package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.sdl.SDL_GPUVulkanOptions;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceShaderDrawParametersFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanFeatureRequestTest {
    @ParameterizedTest
    @CsvSource({"true,true,true,true", "false,true,false,true", "true,true,true,false", "false,true,true,false",
        "true,true,false,false", "true,false,false,false", "false,true,false,false"})
    void sdlReceivesTheSameFeatureMaskWithAndWithoutVulkanBindings(boolean storageWrites, boolean drawParameters,
                                                                  boolean multiDraw, boolean zeroInitialize) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            Device.Attempt attempt = new Device.Attempt(storageWrites, false, drawParameters, multiDraw, zeroInitialize);
            SDL_GPUVulkanOptions options = VulkanFeatureRequest.create(stack, attempt);
            SDL_GPUVulkanOptions raw = VulkanFeatureRequest.withoutBindings(stack, attempt);
            assertEquals(zeroInitialize ? VK13.VK_API_VERSION_1_3 : drawParameters ? VK11.VK_API_VERSION_1_1 : VK10.VK_API_VERSION_1_0,
                options.vulkan_api_version());
            assertEquals(options.vulkan_api_version(), raw.vulkan_api_version());
            if (storageWrites || multiDraw) {
                VkPhysicalDeviceFeatures features = VkPhysicalDeviceFeatures.create(options.vulkan_10_physical_device_features());
                assertEquals(multiDraw, features.multiDrawIndirect());
                assertEquals(multiDraw, features.drawIndirectFirstInstance());
                assertEquals(storageWrites, features.vertexPipelineStoresAndAtomics());
                assertEquals(storageWrites, features.fragmentStoresAndAtomics());
                assertEquals(storageWrites, features.shaderStorageImageWriteWithoutFormat());
                assertFalse(features.shaderClipDistance());
                assertEquals(MemoryUtilities.memByteBuffer(features.address(), features.sizeof()),
                    MemoryUtilities.memByteBuffer(raw.vulkan_10_physical_device_features(), features.sizeof()));
            } else {
                assertEquals(0, options.vulkan_10_physical_device_features());
                assertEquals(0, raw.vulkan_10_physical_device_features());
            }
            long featuresPtr = options.feature_list();
            long rawPtr = raw.feature_list();
            if (zeroInitialize) {
                var features = VkPhysicalDeviceVulkan13Features.create(featuresPtr);
                var rawFeatures = VkPhysicalDeviceVulkan13Features.create(rawPtr);
                assertEquals(VK13.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES, features.sType());
                assertTrue(features.shaderZeroInitializeWorkgroupMemory());
                featuresPtr = features.pNext();
                rawPtr = rawFeatures.pNext();
                assertEquals(features.sType(), rawFeatures.sType());
                int first = VkPhysicalDeviceVulkan13Features.ROBUSTIMAGEACCESS;
                assertEquals(MemoryUtilities.memByteBuffer(features.address() + first, features.sizeof() - first),
                    MemoryUtilities.memByteBuffer(rawFeatures.address() + first, features.sizeof() - first));
            }
            if (drawParameters) {
                var features = VkPhysicalDeviceShaderDrawParametersFeatures.create(featuresPtr);
                assertTrue(features.shaderDrawParameters());
                assertEquals(VK11.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_DRAW_PARAMETERS_FEATURES, features.sType());
                assertEquals(0, features.pNext());
                assertEquals(MemoryUtilities.memByteBuffer(features.address(), features.sizeof()),
                    MemoryUtilities.memByteBuffer(rawPtr, features.sizeof()));
            } else {
                assertEquals(0, options.feature_list());
                assertEquals(0, raw.feature_list());
            }
        }
    }
}
