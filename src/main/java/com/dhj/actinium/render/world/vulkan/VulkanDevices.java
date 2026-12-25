package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.framegeneration.VulkanDevice;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceIDProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.dhj.actinium.render.world.vulkan.VulkanSwapchain.check;
import static org.lwjgl.opengl.EXTMemoryObject.*;
import static org.lwjgl.vulkan.KHRGetPhysicalDeviceProperties2.vkGetPhysicalDeviceProperties2KHR;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceProperties2;

/** Shares physical device properties between addon selection and presentation diagnostics. */
public final class VulkanDevices {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/Vulkan");
    private static final UUID UNKNOWN_UUID = new UUID(0, 0);

    private VulkanDevices() {
    }

    static void logSelection(VkDevice device, int family) {
        VkPhysicalDevice selected = device.getPhysicalDevice();
        List<UUID> glIds = openGlDevices();
        try {
            var vk = device.getCapabilities();
            LOGGER.info("Vulkan presentation queueFamily={} enabled VK_KHR_external_memory_win32={} VK_KHR_external_semaphore_win32={}",
                family, vk.VK_KHR_external_memory_win32, vk.VK_KHR_external_semaphore_win32);
            var devices = enumerate(selected.getInstance());
            for (int index = 0; index < devices.size(); index++) {
                var gpu = devices.get(index);
                logDevice(index, gpu, gpu.physicalDevice().address() == selected.address(), glIds);
            }
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("Could not identify Vulkan presentation devices", failure);
        }
    }

    private static List<UUID> openGlDevices() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var gl = GL.getCapabilities();
            List<UUID> ids = new ArrayList<>();
            if (gl.GL_EXT_memory_object || gl.GL_EXT_semaphore) {
                int count = GLSMQueries.glGetInteger(GL_NUM_DEVICE_UUIDS_EXT);
                for (int i = 0; i < count; i++) {
                    ByteBuffer bytes = stack.calloc(GL_UUID_SIZE_EXT);
                    glGetUnsignedBytei_vEXT(GL_DEVICE_UUID_EXT, i, bytes);
                    UUID id = uuid(bytes);
                    if (!UNKNOWN_UUID.equals(id)) ids.add(id);
                }
            }
            LOGGER.info("OpenGL renderer={} deviceUUIDs={} GL_EXT_memory_object_win32={} GL_EXT_semaphore_win32={}",
                GLSMQueries.glGetString(GL11.GL_RENDERER), ids, gl.GL_EXT_memory_object_win32, gl.GL_EXT_semaphore_win32);
            return ids;
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("Could not identify the OpenGL devices for Vulkan presentation", failure);
            return List.of();
        }
    }

    public static List<VulkanDevice> enumerate(VkInstance instance) {
        for (int attempt = 0; ; attempt++) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var count = stack.ints(0);
                check(vkEnumeratePhysicalDevices(instance, count, null), "count physical devices");
                if (count.get(0) == 0) return List.of();
                var handles = stack.mallocPointer(count.get(0));
                int result = vkEnumeratePhysicalDevices(instance, count, handles);
                // The device list can grow between the two calls. Retry once on the render thread.
                if (result == VK_INCOMPLETE && attempt == 0) continue;
                check(result, "enumerate physical devices");
                List<VulkanDevice> devices = new ArrayList<>(count.get(0));
                for (int i = 0; i < count.get(0); i++) {
                    devices.add(describe(new VkPhysicalDevice(handles.get(i), instance)));
                }
                return List.copyOf(devices);
            }
        }
    }

    private static VulkanDevice describe(VkPhysicalDevice gpu) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var caps = gpu.getCapabilities();
            var id = VkPhysicalDeviceIDProperties.calloc(stack).sType$Default();
            var info = VkPhysicalDeviceProperties2.calloc(stack).sType$Default().pNext(id);
            var props = info.properties();
            if (caps.Vulkan11) {
                vkGetPhysicalDeviceProperties2(gpu, info);
            } else if (caps.VK_KHR_get_physical_device_properties2 && (caps.VK_KHR_external_memory_capabilities
                || caps.VK_KHR_external_semaphore_capabilities || caps.VK_KHR_external_fence_capabilities)) {
                vkGetPhysicalDeviceProperties2KHR(gpu, info);
            } else {
                vkGetPhysicalDeviceProperties(gpu, props);
            }
            UUID deviceId = uuid(id.deviceUUID());
            return new VulkanDevice(gpu, props.deviceNameString(), UNKNOWN_UUID.equals(deviceId) ? null : deviceId,
                props.vendorID(), props.deviceID(), props.deviceType(), props.apiVersion(), props.driverVersion());
        }
    }

    private static void logDevice(int index, VulkanDevice gpu, boolean selected, List<UUID> glIds) {
        int api = gpu.apiVersion();
        UUID id = gpu.uuid();
        LOGGER.info("Vulkan device[{}] {} vendor=0x{} device=0x{} type={} api={}.{}.{} driverRaw=0x{} uuid={} selected={} glMatch={}",
            index, gpu.name(), Integer.toHexString(gpu.vendorId()), Integer.toHexString(gpu.deviceId()),
            gpu.type(), VK_API_VERSION_MAJOR(api), VK_API_VERSION_MINOR(api), VK_API_VERSION_PATCH(api),
            Integer.toHexString(gpu.driverVersion()), id != null ? id : "unknown", selected,
            id != null && !glIds.isEmpty() ? glIds.contains(id) : "unknown");
    }

    private static UUID uuid(ByteBuffer bytes) {
        bytes.order(ByteOrder.BIG_ENDIAN);
        return new UUID(bytes.getLong(0), bytes.getLong(Long.BYTES));
    }
}
