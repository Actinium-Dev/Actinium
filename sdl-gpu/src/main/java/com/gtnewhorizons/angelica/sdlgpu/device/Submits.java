package com.gtnewhorizons.angelica.sdlgpu.device;

import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseGPUFence;
import static org.lwjgl.sdl.SDLGPU.SDL_SetGPUSwapchainParameters;
import static org.lwjgl.sdl.SDLGPU.SDL_SubmitGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_SubmitGPUCommandBufferAndAcquireFence;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitForGPUIdle;

public final class Submits {
    private static final Object LOCK = new Object();

    private Submits() {}

    public static boolean submit(long commandBuffer) {
        synchronized (LOCK) {
            return SDL_SubmitGPUCommandBuffer(commandBuffer);
        }
    }

    public static long submitAndAcquireFence(long commandBuffer) {
        synchronized (LOCK) {
            return SDL_SubmitGPUCommandBufferAndAcquireFence(commandBuffer);
        }
    }

    static void releaseFence(long device, long fence, boolean serialize) {
        if (serialize) {
            synchronized (LOCK) {
                SDL_ReleaseGPUFence(device, fence);
            }
        } else {
            SDL_ReleaseGPUFence(device, fence);
        }
    }

    static boolean waitIdle(long device, boolean serialize) {
        if (!serialize) return SDL_WaitForGPUIdle(device);
        synchronized (LOCK) {
            return SDL_WaitForGPUIdle(device);
        }
    }

    static boolean setSwapchainParameters(long device, long window, int composition, int presentMode, boolean serialize) {
        if (!serialize) return SDL_SetGPUSwapchainParameters(device, window, composition, presentMode);
        synchronized (LOCK) {
            return SDL_SetGPUSwapchainParameters(device, window, composition, presentMode);
        }
    }

    static boolean flushCompleted(long device) {
        final long commandBuffer = SDL_AcquireGPUCommandBuffer(device);
        return commandBuffer != 0 && submit(commandBuffer);
    }
}
