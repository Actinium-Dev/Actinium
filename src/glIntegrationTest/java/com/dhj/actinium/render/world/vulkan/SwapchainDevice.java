package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.framegeneration.VulkanDevice;
import com.dhj.actinium.api.render.framegeneration.VulkanFrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.VulkanImage;
import com.dhj.actinium.api.render.world.RenderSize;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.mockito.MockMakers;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import static com.dhj.actinium.render.world.vulkan.VulkanSwapchain.check;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.system.MemoryUtil.memByteBuffer;
import static org.lwjgl.vulkan.EXTSurfaceMaintenance1.VK_EXT_SURFACE_MAINTENANCE_1_EXTENSION_NAME;
import static org.lwjgl.vulkan.EXTSwapchainMaintenance1.VK_EXT_SWAPCHAIN_MAINTENANCE_1_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRGetSurfaceCapabilities2.VK_KHR_GET_SURFACE_CAPABILITIES_2_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRSurface.VK_KHR_SURFACE_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRWin32Surface.VK_KHR_WIN32_SURFACE_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRWin32Surface.vkGetPhysicalDeviceWin32PresentationSupportKHR;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.VK_API_VERSION_1_1;
import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceFeatures2;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** Test-owned Vulkan resources. The addon supplies real transfer images without importing any GL objects. */
final class SwapchainDevice implements AutoCloseable {
    private final Deque<Runnable> release = new ArrayDeque<>();
    private VkInstance instance;
    private VkPhysicalDevice physical;
    private VkDevice device;
    private VkQueue queue;
    private int family;
    private long pool;
    private VkCommandBuffer commands;
    private final boolean maintenance;

    SwapchainDevice(boolean maintenance) {
        this(maintenance, null);
    }

    SwapchainDevice(boolean maintenance, UUID selected) {
        this.maintenance = maintenance;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            createInstance(stack);
            var candidates = selected == null ? VulkanDevice.enumerate(instance)
                : List.of(VulkanDevice.find(instance, selected).orElseThrow());
            selectDevice(candidates);
            createDevice(stack);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void createInstance(MemoryStack stack) {
        var extensions = stack.mallocPointer(4);
        extensions.put(stack.UTF8(VK_KHR_SURFACE_EXTENSION_NAME)).put(stack.UTF8(VK_KHR_WIN32_SURFACE_EXTENSION_NAME));
        if (maintenance) {
            assumeTrue(extension(null, VK_EXT_SURFACE_MAINTENANCE_1_EXTENSION_NAME), "No surface maintenance support");
            extensions.put(stack.UTF8(VK_KHR_GET_SURFACE_CAPABILITIES_2_EXTENSION_NAME))
                .put(stack.UTF8(VK_EXT_SURFACE_MAINTENANCE_1_EXTENSION_NAME));
        }
        var app = VkApplicationInfo.calloc(stack).sType$Default().apiVersion(VK_API_VERSION_1_1);
        var info = VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(app)
            .ppEnabledExtensionNames(extensions.flip());
        var pointer = stack.mallocPointer(1);
        check(vkCreateInstance(info, null, pointer), "create the test instance");
        instance = new VkInstance(pointer.get(0), info);
        release.push(() -> vkDestroyInstance(instance, null));
    }

    private static boolean extension(VkPhysicalDevice gpu, String name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer count = stack.ints(0);
            check(gpu == null ? vkEnumerateInstanceExtensionProperties((ByteBuffer) null, count, null)
                : vkEnumerateDeviceExtensionProperties(gpu, (ByteBuffer) null, count, null), "count extensions");
            try (var properties = VkExtensionProperties.malloc(count.get(0))) {
                check(gpu == null ? vkEnumerateInstanceExtensionProperties((ByteBuffer) null, count, properties)
                    : vkEnumerateDeviceExtensionProperties(gpu, (ByteBuffer) null, count, properties), "query extensions");
                return properties.stream().anyMatch(property -> property.extensionNameString().equals(name));
            }
        }
    }

    private void selectDevice(List<VulkanDevice> candidates) {
        for (var candidate : candidates) {
            family = presentationFamily(candidate.physicalDevice(), maintenance);
            if (family >= 0) {
                physical = candidate.physicalDevice();
                return;
            }
        }
        abort("No compatible Win32 presentation queue, maintenance=" + maintenance);
    }

    static int presentationFamily(VkPhysicalDevice gpu, boolean maintenance) {
        if (!extension(gpu, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) return -1;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (maintenance) {
                if (!extension(gpu, VK_EXT_SWAPCHAIN_MAINTENANCE_1_EXTENSION_NAME)) return -1;
                var feature = VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT.calloc(stack).sType$Default();
                vkGetPhysicalDeviceFeatures2(gpu, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(feature));
                if (!feature.swapchainMaintenance1()) return -1;
            }
            IntBuffer count = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(gpu, count, null);
            var families = VkQueueFamilyProperties.malloc(count.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(gpu, count, families);
            for (int i = 0; i < families.capacity(); i++) {
                if ((families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0
                    && vkGetPhysicalDeviceWin32PresentationSupportKHR(gpu, i)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void createDevice(MemoryStack stack) {
        var queueInfo = VkDeviceQueueCreateInfo.calloc(1, stack).sType$Default()
            .queueFamilyIndex(family).pQueuePriorities(stack.floats(1f));
        var extensions = stack.mallocPointer(2).put(stack.UTF8(VK_KHR_SWAPCHAIN_EXTENSION_NAME));
        var info = VkDeviceCreateInfo.calloc(stack).sType$Default().pQueueCreateInfos(queueInfo);
        if (maintenance) {
            extensions.put(stack.UTF8(VK_EXT_SWAPCHAIN_MAINTENANCE_1_EXTENSION_NAME));
            info.pNext(VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT.calloc(stack)
                .sType$Default().swapchainMaintenance1(true));
        }
        info.ppEnabledExtensionNames(extensions.flip());
        var pointer = stack.mallocPointer(1);
        check(vkCreateDevice(physical, info, null, pointer), "create a presentation device");
        device = new VkDevice(pointer.get(0), physical, info);
        release.push(() -> vkDestroyDevice(device, null));
        vkGetDeviceQueue(device, family, 0, pointer);
        queue = new VkQueue(pointer.get(0), device);
        var poolInfo = VkCommandPoolCreateInfo.calloc(stack).sType$Default().queueFamilyIndex(family);
        var handle = stack.mallocLong(1);
        check(vkCreateCommandPool(device, poolInfo, null, handle), "create test pool");
        pool = handle.get(0);
        release.push(() -> vkDestroyCommandPool(device, pool, null));
        var allocation = VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
            .commandPool(pool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1);
        check(vkAllocateCommandBuffers(device, allocation, pointer), "allocate test commands");
        commands = new VkCommandBuffer(pointer.get(0), device);
    }

    VulkanFrameGenerationSession session() {
        var session = mock(VulkanFrameGenerationSession.class, withSettings().mockMaker(MockMakers.PROXY));
        when(session.presentationQueue()).thenReturn(queue);
        when(session.presentationQueueFamily()).thenReturn(family);
        when(session.swapchainMaintenanceEnabled()).thenReturn(maintenance);
        return session;
    }

    private long memory(MemoryStack stack, VkMemoryRequirements requirements, int flags) {
        var properties = VkPhysicalDeviceMemoryProperties.malloc(stack);
        vkGetPhysicalDeviceMemoryProperties(physical, properties);
        for (int i = 0; i < properties.memoryTypeCount(); i++) {
            if ((requirements.memoryTypeBits() & 1 << i) == 0
                || (properties.memoryTypes(i).propertyFlags() & flags) != flags) continue;
            var info = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                .memoryTypeIndex(i).allocationSize(requirements.size());
            var handle = stack.mallocLong(1);
            check(vkAllocateMemory(device, info, null, handle), "allocate test memory");
            long memory = handle.get(0);
            release.push(() -> vkFreeMemory(device, memory, null));
            return memory;
        }
        throw new IllegalStateException("No compatible Vulkan memory type");
    }

    private long image(MemoryStack stack, RenderSize size, int format) {
        var info = VkImageCreateInfo.calloc(stack).sType$Default().imageType(VK_IMAGE_TYPE_2D)
            .format(format).mipLevels(1).arrayLayers(1).samples(VK_SAMPLE_COUNT_1_BIT).tiling(VK_IMAGE_TILING_OPTIMAL)
            .usage(VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
            .sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        info.extent().set(size.width(), size.height(), 1);
        var handle = stack.mallocLong(1);
        check(vkCreateImage(device, info, null, handle), "create test image");
        long image = handle.get(0);
        long allocation;
        try {
            var requirements = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(device, image, requirements);
            allocation = memory(stack, requirements, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        } finally {
            release.push(() -> vkDestroyImage(device, image, null));
        }
        check(vkBindImageMemory(device, image, allocation, 0), "bind test image");
        return image;
    }

    private record Staging(long buffer, ByteBuffer bytes) {}

    private Staging staging(MemoryStack stack, int length) {
        var info = VkBufferCreateInfo.calloc(stack).sType$Default().size(length)
            .usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT)
            .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
        var handle = stack.mallocLong(1);
        check(vkCreateBuffer(device, info, null, handle), "create test buffer");
        long buffer = handle.get(0);
        long allocation;
        try {
            var requirements = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, requirements);
            allocation = memory(stack, requirements,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        } finally {
            release.push(() -> vkDestroyBuffer(device, buffer, null));
        }
        check(vkBindBufferMemory(device, buffer, allocation, 0), "bind test buffer");
        var address = stack.mallocPointer(1);
        check(vkMapMemory(device, allocation, 0, length, 0, address), "map test buffer");
        release.push(() -> vkUnmapMemory(device, allocation));
        return new Staging(buffer, memByteBuffer(address.get(0), length));
    }

    private long semaphore(MemoryStack stack) {
        var handle = stack.mallocLong(1);
        check(vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(stack).sType$Default(), null, handle),
            "create provider semaphore");
        long semaphore = handle.get(0);
        release.push(() -> vkDestroySemaphore(device, semaphore, null));
        return semaphore;
    }

    private void begin(MemoryStack stack) {
        check(vkQueueWaitIdle(queue), "wait for test commands");
        check(vkResetCommandPool(device, pool, 0), "reset test pool");
        check(vkBeginCommandBuffer(commands, VkCommandBufferBeginInfo.calloc(stack).sType$Default()),
            "begin test commands");
    }

    private void layout(MemoryStack stack, long image, boolean toSource) {
        var barrier = VkImageMemoryBarrier.calloc(1, stack).sType$Default().image(image)
            .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
            .oldLayout(toSource ? VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL : VK_IMAGE_LAYOUT_UNDEFINED)
            .newLayout(toSource ? VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL : VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
            .srcAccessMask(toSource ? VK_ACCESS_TRANSFER_WRITE_BIT : 0)
            .dstAccessMask(toSource ? VK_ACCESS_TRANSFER_READ_BIT : VK_ACCESS_TRANSFER_WRITE_BIT);
        barrier.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
        vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
            0, null, null, barrier);
    }

    private static VkBufferImageCopy.Buffer rectangle(MemoryStack stack, RenderSize size) {
        var region = VkBufferImageCopy.calloc(1, stack);
        region.imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        region.imageExtent().set(size.width(), size.height(), 1);
        return region;
    }

    VulkanImage upload(RenderSize size, byte[] rgba, boolean flip) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long image = image(stack, size, VK_FORMAT_R8G8B8A8_UNORM);
            var staging = staging(stack, rgba.length);
            staging.bytes.put(rgba);
            begin(stack);
            layout(stack, image, false);
            vkCmdCopyBufferToImage(commands, staging.buffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                rectangle(stack, size));
            layout(stack, image, true);
            check(vkEndCommandBuffer(commands), "end upload");
            long ready = semaphore(stack);
            var submit = VkSubmitInfo.calloc(stack).sType$Default().pCommandBuffers(stack.pointers(commands))
                .pSignalSemaphores(stack.longs(ready));
            check(vkQueueSubmit(queue, submit, VK_NULL_HANDLE), "upload test image");
            return new VulkanImage(image, ready, semaphore(stack), flip);
        }
    }

    /** Chains subsequent reads on the release signal from the preceding presentation. */
    void recycle(VulkanImage image) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var submit = VkSubmitInfo.calloc(stack).sType$Default().waitSemaphoreCount(1)
                .pWaitSemaphores(stack.longs(image.releasedSemaphore()))
                .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_TRANSFER_BIT))
                .pSignalSemaphores(stack.longs(image.readySemaphore()));
            check(vkQueueSubmit(queue, submit, VK_NULL_HANDLE), "recycle provider image");
        }
    }

    byte[] readBlit(VulkanImage image, RenderSize size) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long target = image(stack, size, VK_FORMAT_B8G8R8A8_UNORM);
            var staging = staging(stack, size.width() * size.height() * 4);
            begin(stack);
            layout(stack, target, false);
            SwapchainImages.blit(stack, commands, image, target, size);
            layout(stack, target, true);
            vkCmdCopyImageToBuffer(commands, target, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                staging.buffer, rectangle(stack, size));
            var read = VkMemoryBarrier.calloc(1, stack).sType$Default()
                .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_HOST_READ_BIT);
            vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                0, read, null, null);
            check(vkEndCommandBuffer(commands), "finish test blit");
            var submit = VkSubmitInfo.calloc(stack).sType$Default().pCommandBuffers(stack.pointers(commands))
                .waitSemaphoreCount(1).pWaitSemaphores(stack.longs(image.readySemaphore()))
                .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_TRANSFER_BIT));
            check(vkQueueSubmit(queue, submit, VK_NULL_HANDLE), "submit test blit");
            check(vkQueueWaitIdle(queue), "read the blit output");
            byte[] data = new byte[staging.bytes.capacity()];
            staging.bytes.get(data);
            return data;
        }
    }

    @Override
    public void close() {
        try {
            if (queue != null) check(vkQueueWaitIdle(queue), "drain the test queue");
        } finally {
            while (!release.isEmpty()) release.pop().run();
        }
    }
}
