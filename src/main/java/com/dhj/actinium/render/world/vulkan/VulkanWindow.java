package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Provides a Vulkan-only presentation surface while Minecraft keeps its SDL window and GL context. */
public interface VulkanWindow extends AutoCloseable {
    /** Checks the optional host without initializing SDL, Win32 or Vulkan bindings. */
    static @Nullable String unsupported() {
        if (!System.getProperty("os.name").startsWith("Windows")) {
            return "Vulkan presentation needs a Win32 window";
        }
        Check missing = DependencyVerifier.firstMissing(VulkanWindow.class, List.of(
            new Check("/top/outlands/foundation/boot/MainThreadExecutor.class", "Missing Outlands window executor"),
            new Check("/org/lwjgl/MainThread.class", "Missing Outlands main-thread API"),
            new Check("/org/lwjgl/opengl/DisplayEvents.class", "Missing Outlands window callbacks"),
            new Check("/org/lwjgl/sdl/SDLVideo.class", "Missing SDL window bindings"),
            new Check("/org/lwjgl/system/windows/User32.class", "Missing Win32 window bindings")
        ));
        return missing == null ? null : missing.errorMessage();
    }

    /** Creates a hidden child of the Outlands display at native pixel dimensions. */
    static VulkanWindow open(RenderSize size) {
        requireHost();
        return OutlandsWindow.open(size);
    }

    /** Creates a hidden child on behalf of an SDL host already running on its video thread. */
    static VulkanWindow open(long sdlParent, RenderSize size) {
        requireHost();
        return OutlandsWindow.open(sdlParent, size);
    }

    /** Runs cleanup on the Display.destroy caller before GL teardown and returns a cancellation action. */
    static Runnable onParentClosing(Runnable callback) {
        requireHost();
        return OutlandsWindow.onClosing(callback);
    }

    private static void requireHost() {
        String reason = unsupported();
        if (reason != null) throw new UnsupportedOperationException(reason);
    }

    /** Returns the child HWND for VkWin32SurfaceCreateInfoKHR. */
    long hwnd();

    /** Returns the module instance associated with the child window class. */
    long hinstance();

    /** Matches the native framebuffer in pixels before the swapchain is rebuilt. */
    void resize(RenderSize size);

    /** Shows or hides the presentation surface without moving focus from Minecraft. */
    void visible(boolean shown);

    /** Destroys the window on its owning thread after Vulkan releases the swapchain and surface. */
    @Override
    void close();
}
