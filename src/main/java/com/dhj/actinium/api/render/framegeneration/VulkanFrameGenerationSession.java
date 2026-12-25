package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.world.RenderSize;
import org.lwjgl.vulkan.VkQueue;

/**
 * Selects presentation on an independent Win32 Vulkan window while Minecraft renders with OpenGL.
 * The addon supplies LWJGL Vulkan, an instance with VK_KHR_surface and VK_KHR_win32_surface, and a
 * device with VK_KHR_swapchain. It must match the physical device used for GL resource sharing.
 * Actinium releases its surface and swapchain before closing the session.
 */
public interface VulkanFrameGenerationSession extends FrameGenerationSession {
    /**
     * Returns the same graphics queue for this session. Its family must support presentation to Win32.
     * Serialize access with the render thread, including host queue submissions and teardown.
     */
    VkQueue presentationQueue();

    /** Returns the queue family index used at device creation for presentationQueue(). */
    int presentationQueueFamily();

    /**
     * Enables presentation fences when device creation enabled both KHR or EXT swapchain maintenance
     * and its swapchainMaintenance1 feature. Other devices use the base swapchain lifecycle.
     */
    default boolean swapchainMaintenanceEnabled() {
        return false;
    }

    /**
     * Supplies a presentation copy of a generated or complete GL texture at native size. The addon owns
     * memory sharing, queue ownership and synchronization with OpenGL. Order the copy before reuse of
     * the borrowed GL texture and submit the ready signal before returning. Flush the producing GL
     * context if needed. Do not queue a wait for this image's release before a successful submission.
     * A failed submission cannot signal release. Discard its synchronization objects on session close.
     */
    VulkanImage acquireImage(int texture, RenderSize size);
}
