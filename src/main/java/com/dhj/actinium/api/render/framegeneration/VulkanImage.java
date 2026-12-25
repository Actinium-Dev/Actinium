package com.dhj.actinium.api.render.framegeneration;

/**
 * An addon-owned optimal-tiling VK_FORMAT_R8G8B8A8_UNORM image with one sample and TRANSFER_SRC usage.
 * Supply level zero, layer zero in VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL on the presentation queue family.
 * Actinium waits for the binary ready semaphore and signals the binary released semaphore after the blit.
 * Reuse the image only after waiting for release. If submission fails, retire the image when the session
 * closes without waiting for a signal from a failed submission. Set flipY for bottom-left GL storage.
 */
public record VulkanImage(long image, long readySemaphore, long releasedSemaphore, boolean flipY) {
    public VulkanImage {
        if (image == 0 || readySemaphore == 0 || releasedSemaphore == 0 || readySemaphore == releasedSemaphore) {
            throw new IllegalArgumentException("Presentation requires an image and two distinct binary semaphores");
        }
    }
}
