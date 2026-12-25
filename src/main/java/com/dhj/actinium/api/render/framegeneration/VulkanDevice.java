package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.render.world.vulkan.VulkanDevices;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A physical device from the addon's Vulkan instance. The handle is valid only while that instance
 * lives. Persist the UUID for selection across instances. It is null when the driver or instance
 * cannot report a device UUID. Numeric properties use Vulkan's native values.
 */
public record VulkanDevice(VkPhysicalDevice physicalDevice, String name, @Nullable UUID uuid,
                           int vendorId, int deviceId, int type, int apiVersion, int driverVersion) {
    /** Lists all devices in driver order. The addon checks queue and extension support before use. */
    public static List<VulkanDevice> enumerate(VkInstance instance) {
        return VulkanDevices.enumerate(Objects.requireNonNull(instance, "instance"));
    }

    /** Resolves a saved device UUID in the current instance before creating the logical device. */
    public static Optional<VulkanDevice> find(VkInstance instance, UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return enumerate(instance).stream().filter(device -> uuid.equals(device.uuid())).findFirst();
    }
}
