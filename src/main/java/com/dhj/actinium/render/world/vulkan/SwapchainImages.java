package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.framegeneration.VulkanFrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.VulkanImage;
import com.dhj.actinium.api.render.world.RenderSize;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkSwapchainPresentFenceInfoKHR;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.dhj.actinium.render.world.vulkan.VulkanSwapchain.check;
import static org.lwjgl.vulkan.KHRSurface.VK_ERROR_SURFACE_LOST_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

/** A reusable transfer submission and one presentation semaphore per swapchain image. */
final class SwapchainImages implements AutoCloseable {
    private static final long ACQUIRE_TIMEOUT = TimeUnit.SECONDS.toNanos(1);

    private final VkQueue queue;
    private final VkDevice device;
    private final long swapchain;
    private long[] images;
    private long[] presentSemaphores;
    private long[] presentFences;
    private boolean[] presenting;
    private long pool;
    private VkCommandBuffer commands;
    private long available;
    private long acquired;
    private long transferred;
    private boolean acquiring;
    private boolean submitted;

    SwapchainImages(MemoryStack stack, VkQueue queue, int family, long swapchain, boolean fences) {
        this.queue = queue;
        this.device = queue.getDevice();
        this.swapchain = swapchain;
        try {
            IntBuffer count = stack.ints(0);
            check(vkGetSwapchainImagesKHR(device, swapchain, count, null), "count swapchain images");
            LongBuffer handles = stack.mallocLong(count.get(0));
            check(vkGetSwapchainImagesKHR(device, swapchain, count, handles), "enumerate swapchain images");
            images = new long[count.get(0)];
            handles.get(images);
            presentSemaphores = new long[images.length];
            if (fences) {
                presentFences = new long[images.length];
                presenting = new boolean[images.length];
            }
            var semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack).sType$Default();
            var fenceInfo = VkFenceCreateInfo.calloc(stack).sType$Default();
            LongBuffer handle = stack.mallocLong(1);
            for (int i = 0; i < images.length; i++) {
                check(vkCreateSemaphore(device, semaphoreInfo, null, handle), "create presentation semaphore");
                presentSemaphores[i] = handle.get(0);
                if (fences) {
                    check(vkCreateFence(device, fenceInfo, null, handle), "create presentation fence");
                    presentFences[i] = handle.get(0);
                }
            }
            check(vkCreateSemaphore(device, semaphoreInfo, null, handle), "create acquisition semaphore");
            available = handle.get(0);
            check(vkCreateFence(device, fenceInfo, null, handle), "create acquisition fence");
            acquired = handle.get(0);
            check(vkCreateFence(device, fenceInfo, null, handle), "create transfer fence");
            transferred = handle.get(0);

            var poolInfo = VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                .queueFamilyIndex(family).flags(VK_COMMAND_POOL_CREATE_TRANSIENT_BIT);
            check(vkCreateCommandPool(device, poolInfo, null, handle), "create transfer command pool");
            pool = handle.get(0);
            var allocation = VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                .commandPool(pool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1);
            var pointer = stack.mallocPointer(1);
            check(vkAllocateCommandBuffers(device, allocation, pointer), "allocate transfer commands");
            commands = new VkCommandBuffer(pointer.get(0), device);
        } catch (RuntimeException | Error failure) {
            destroy();
            throw failure;
        }
    }

    int present(MemoryStack stack, VulkanFrameGenerationSession source, int texture, RenderSize size) {
        if (submitted) {
            LongBuffer fences = stack.longs(acquired, transferred);
            check(vkWaitForFences(device, fences, true, -1L), "wait for the previous transfer");
            acquiring = submitted = false;
            check(vkResetFences(device, fences), "reset transfer fences");
            check(vkResetCommandPool(device, pool, 0), "reset transfer commands");
        }
        IntBuffer index = stack.mallocInt(1);
        int acquire = vkAcquireNextImageKHR(device, swapchain, ACQUIRE_TIMEOUT, available, acquired, index);
        if (acquire == VK_ERROR_OUT_OF_DATE_KHR || acquire == VK_TIMEOUT) return acquire;
        if (acquire != VK_SUBOPTIMAL_KHR) check(acquire, "acquire a swapchain image");
        acquiring = true;
        int i = index.get(0);
        if (presentFences != null && presenting[i]) {
            waitForPresent(i);
            check(vkResetFences(device, presentFences[i]), "reset the presentation fence");
        }

        VulkanImage input = Objects.requireNonNull(source.acquireImage(texture, size), "presentation image");
        record(stack, input, images[i], size);
        var submit = VkSubmitInfo.calloc(stack).sType$Default()
            .waitSemaphoreCount(2).pWaitSemaphores(stack.longs(available, input.readySemaphore()))
            .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT))
            .pCommandBuffers(stack.pointers(commands))
            .pSignalSemaphores(stack.longs(presentSemaphores[i], input.releasedSemaphore()));
        check(vkQueueSubmit(queue, submit, transferred), "submit the presentation blit");
        submitted = true;

        var present = VkPresentInfoKHR.calloc(stack).sType$Default().swapchainCount(1)
            .pSwapchains(stack.longs(swapchain)).pImageIndices(index)
            .pWaitSemaphores(stack.longs(presentSemaphores[i]));
        if (presentFences != null) {
            present.pNext(VkSwapchainPresentFenceInfoKHR.calloc(stack).sType$Default()
                .pFences(stack.longs(presentFences[i])));
        }
        int result = vkQueuePresentKHR(queue, present);
        // Even a presentation rejected by the surface queues its waits and releases the acquired image.
        if (presentFences != null) {
            presenting[i] = result == VK_SUCCESS || result == VK_SUBOPTIMAL_KHR
                || result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_ERROR_SURFACE_LOST_KHR;
        }
        if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) return result;
        check(result, "present the Vulkan frame");
        return acquire;
    }

    private void record(MemoryStack stack, VulkanImage source, long target, RenderSize size) {
        var begin = VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
        check(vkBeginCommandBuffer(commands, begin), "begin the presentation blit");
        var barrier = VkImageMemoryBarrier.calloc(1, stack).sType$Default().image(target)
            .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
            .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
            .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
        barrier.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
        vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
            0, null, null, barrier);
        blit(stack, commands, source, target, size);
        barrier.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
            .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(0);
        vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
            0, null, null, barrier);
        check(vkEndCommandBuffer(commands), "finish the presentation blit");
    }

    /** The input stays in transfer-source layout. Blitting also handles BGRA destination channels. */
    static void blit(MemoryStack stack, VkCommandBuffer commands, VulkanImage source, long target, RenderSize size) {
        var region = VkImageBlit.calloc(1, stack);
        region.srcSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        region.dstSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        region.srcOffsets(0).set(0, source.flipY() ? size.height() : 0, 0);
        region.srcOffsets(1).set(size.width(), source.flipY() ? 0 : size.height(), 1);
        region.dstOffsets(1).set(size.width(), size.height(), 1);
        vkCmdBlitImage(commands, source.image(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
            target, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK_FILTER_NEAREST);
    }

    private void waitForPresent(int index) {
        check(vkWaitForFences(device, presentFences[index], true, -1L), "wait for presentation");
        presenting[index] = false;
    }

    @Override
    public void close() {
        try {
            // A provider exception can leave the acquisition signal pending with no queue submission.
            if (acquiring) check(vkWaitForFences(device, acquired, true, -1L), "wait for acquisition");
            if (presentFences == null) {
                check(vkQueueWaitIdle(queue), "retire the presentation queue");
            } else {
                if (submitted) check(vkWaitForFences(device, transferred, true, -1L), "retire the pending blit");
                for (int i = 0; i < presentFences.length; i++) {
                    if (presenting[i]) waitForPresent(i);
                }
            }
        } finally {
            destroy();
        }
    }

    private void destroy() {
        if (pool != 0) vkDestroyCommandPool(device, pool, null);
        if (transferred != 0) vkDestroyFence(device, transferred, null);
        if (acquired != 0) vkDestroyFence(device, acquired, null);
        if (available != 0) vkDestroySemaphore(device, available, null);
        if (presentFences != null) {
            for (long fence : presentFences) if (fence != 0) vkDestroyFence(device, fence, null);
        }
        if (presentSemaphores != null) {
            for (long semaphore : presentSemaphores) if (semaphore != 0) vkDestroySemaphore(device, semaphore, null);
        }
        vkDestroySwapchainKHR(device, swapchain, null);
    }
}
