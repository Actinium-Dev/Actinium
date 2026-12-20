package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.framegeneration.VulkanFrameGenerationSession;
import com.dhj.actinium.api.render.world.RenderSize;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSurfaceFormatKHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.lwjgl.vulkan.VkWin32SurfaceCreateInfoKHR;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Objects;

import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.KHRWin32Surface.vkCreateWin32SurfaceKHR;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Presents addon images on the Vulkan-only child window. The caller owns the window and device,
 * and serializes access to the borrowed graphics queue for the lifetime of this object.
 */
public final class VulkanSwapchain implements AutoCloseable {
    private final VulkanWindow window;
    private final VulkanFrameGenerationSession source;
    private final VkQueue queue;
    private final VkDevice device;
    private final VkPhysicalDevice physical;
    private final int family;
    private final boolean presentFences;
    private long surface;
    private SwapchainImages images;
    private RenderSize size;
    private boolean vsync;
    private boolean rebuild;

    /** Validates the actual surface before accepting provider images or creating GPU work. */
    public VulkanSwapchain(VulkanWindow window, VulkanFrameGenerationSession source) {
        this.window = Objects.requireNonNull(window, "window");
        this.source = Objects.requireNonNull(source, "source");
        queue = Objects.requireNonNull(source.presentationQueue(), "presentationQueue");
        device = queue.getDevice();
        physical = device.getPhysicalDevice();
        family = source.presentationQueueFamily();
        VulkanDevices.logSelection(device, family);
        presentFences = source.swapchainMaintenanceEnabled();
        var instanceCaps = physical.getCapabilities();
        var caps = device.getCapabilities();
        if (!instanceCaps.VK_KHR_surface || !instanceCaps.VK_KHR_win32_surface || !caps.VK_KHR_swapchain) {
            throw new IllegalArgumentException("The addon must enable Win32 surfaces and VK_KHR_swapchain");
        }
        if (presentFences && !caps.VK_EXT_swapchain_maintenance1 && !caps.VK_KHR_swapchain_maintenance1) {
            throw new IllegalArgumentException("Presentation fences require swapchain maintenance");
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer count = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(physical, count, null);
            if (family < 0 || family >= count.get(0)) {
                throw new IllegalArgumentException("Invalid Vulkan queue family " + family);
            }
            var families = VkQueueFamilyProperties.malloc(count.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(physical, count, families);
            if ((families.get(family).queueFlags() & VK_QUEUE_GRAPHICS_BIT) == 0) {
                throw new IllegalArgumentException("Blitting presentation images requires a graphics queue");
            }
            var info = VkWin32SurfaceCreateInfoKHR.calloc(stack).sType$Default()
                .hinstance(window.hinstance()).hwnd(window.hwnd());
            LongBuffer handle = stack.mallocLong(1);
            check(vkCreateWin32SurfaceKHR(physical.getInstance(), info, null, handle), "create Win32 surface");
            surface = handle.get(0);
            IntBuffer supported = stack.ints(0);
            check(vkGetPhysicalDeviceSurfaceSupportKHR(physical, family, surface, supported), "query surface support");
            if (supported.get(0) == VK_FALSE) {
                throw new IllegalArgumentException("The addon's queue cannot present to the child window");
            }
            if (!canBlit(stack, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_FEATURE_BLIT_SRC_BIT)) {
                throw new UnsupportedOperationException("Vulkan cannot blit from RGBA8");
            }
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /**
     * Queues one image, returning false if the surface needs a new display frame. An unsuccessful
     * acquire never borrows a source texture. A suboptimal presentation still counts as displayed.
     */
    public boolean present(int texture, RenderSize size, boolean vsync) {
        if (surface == VK_NULL_HANDLE) throw new IllegalStateException("The Vulkan surface has closed");
        if (texture <= 0) throw new IllegalArgumentException("Missing presentation texture");
        Objects.requireNonNull(size, "size");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (images == null || rebuild || !size.equals(this.size) || vsync != this.vsync) {
                releaseImages();
                // A failed resize can leave the child at a different extent than the last successful swapchain.
                window.resize(size);
                if (!createImages(stack, size, vsync)) return false;
                this.size = size;
                this.vsync = vsync;
                rebuild = false;
            }
            int result = images.present(stack, source, texture, size);
            rebuild = result == VK_SUBOPTIMAL_KHR || result == VK_ERROR_OUT_OF_DATE_KHR;
            return result == VK_SUCCESS || result == VK_SUBOPTIMAL_KHR;
        } catch (RuntimeException | Error failure) {
            rebuild = true;
            throw failure;
        }
    }

    private boolean createImages(MemoryStack stack, RenderSize size, boolean vsync) {
        var caps = VkSurfaceCapabilitiesKHR.malloc(stack);
        check(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physical, surface, caps), "query surface capabilities");
        var extent = caps.currentExtent();
        if (extent.width() != size.width() || extent.height() != size.height()) return false;
        if ((caps.supportedUsageFlags() & VK_IMAGE_USAGE_TRANSFER_DST_BIT) == 0
            || (caps.supportedCompositeAlpha() & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) == 0) {
            throw new UnsupportedOperationException("Vulkan presentation needs opaque transfer destinations");
        }
        int count = caps.minImageCount() + 1;
        if (caps.maxImageCount() > 0) count = Math.min(count, caps.maxImageCount());
        var info = VkSwapchainCreateInfoKHR.calloc(stack).sType$Default()
            .surface(surface).minImageCount(count).imageFormat(surfaceFormat(stack))
            .imageColorSpace(VK_COLOR_SPACE_SRGB_NONLINEAR_KHR).imageExtent(extent).imageArrayLayers(1)
            .imageUsage(VK_IMAGE_USAGE_TRANSFER_DST_BIT).imageSharingMode(VK_SHARING_MODE_EXCLUSIVE)
            .preTransform(caps.currentTransform()).compositeAlpha(VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)
            .presentMode(presentMode(stack, vsync)).clipped(true);
        LongBuffer handle = stack.mallocLong(1);
        int result = vkCreateSwapchainKHR(device, info, null, handle);
        if (result == VK_ERROR_OUT_OF_DATE_KHR) return false;
        check(result, "create swapchain");
        images = new SwapchainImages(stack, queue, family, handle.get(0), presentFences);
        return true;
    }

    private boolean canBlit(MemoryStack stack, int format, int feature) {
        var properties = VkFormatProperties.malloc(stack);
        vkGetPhysicalDeviceFormatProperties(physical, format, properties);
        return (properties.optimalTilingFeatures() & feature) != 0;
    }

    private int surfaceFormat(MemoryStack stack) {
        IntBuffer count = stack.ints(0);
        check(vkGetPhysicalDeviceSurfaceFormatsKHR(physical, surface, count, null), "count surface formats");
        var formats = VkSurfaceFormatKHR.malloc(count.get(0), stack);
        check(vkGetPhysicalDeviceSurfaceFormatsKHR(physical, surface, count, formats), "enumerate surface formats");
        for (int i = 0; i < count.get(0); i++) {
            var candidate = formats.get(i);
            if (candidate.colorSpace() != VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) continue;
            // The input already contains display-encoded RGB. An sRGB blit target would encode it again.
            int format = candidate.format();
            if ((format == VK_FORMAT_B8G8R8A8_UNORM || format == VK_FORMAT_R8G8B8A8_UNORM)
                    && canBlit(stack, format, VK_FORMAT_FEATURE_BLIT_DST_BIT)) return format;
        }
        throw new UnsupportedOperationException("Vulkan presentation needs a blit-capable RGBA8 or BGRA8 surface");
    }

    private int presentMode(MemoryStack stack, boolean vsync) {
        if (vsync) return VK_PRESENT_MODE_FIFO_KHR;
        IntBuffer count = stack.ints(0);
        check(vkGetPhysicalDeviceSurfacePresentModesKHR(physical, surface, count, null), "count present modes");
        IntBuffer modes = stack.mallocInt(count.get(0));
        check(vkGetPhysicalDeviceSurfacePresentModesKHR(physical, surface, count, modes), "enumerate present modes");
        int selected = VK_PRESENT_MODE_FIFO_KHR;
        for (int i = 0; i < count.get(0); i++) {
            if (modes.get(i) == VK_PRESENT_MODE_IMMEDIATE_KHR) return VK_PRESENT_MODE_IMMEDIATE_KHR;
            if (modes.get(i) == VK_PRESENT_MODE_MAILBOX_KHR) selected = VK_PRESENT_MODE_MAILBOX_KHR;
        }
        return selected;
    }

    static void check(int result, String operation) {
        if (result != VK_SUCCESS) throw new IllegalStateException("Failed to " + operation + " (VkResult " + result + ")");
    }

    private void releaseImages() {
        if (images != null) {
            SwapchainImages owned = images;
            images = null;
            owned.close();
        }
    }

    /** Retires presentation work and destroys the surface before the caller closes its window. */
    @Override
    public void close() {
        if (surface == VK_NULL_HANDLE) return;
        try {
            releaseImages();
        } finally {
            vkDestroySurfaceKHR(physical.getInstance(), surface, null);
            surface = VK_NULL_HANDLE;
        }
    }
}
