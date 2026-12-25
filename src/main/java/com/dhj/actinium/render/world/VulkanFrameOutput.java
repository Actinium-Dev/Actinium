package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.framegeneration.VulkanFrameGenerationSession;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.world.vulkan.VulkanSwapchain;
import com.dhj.actinium.render.world.vulkan.VulkanWindow;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;

import java.util.List;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Owns the Vulkan child window until the display or the generating session closes. */
final class VulkanFrameOutput implements FrameOutput {
    private final VulkanFrameGenerationSession source;
    private final Runnable unregister;
    private VulkanWindow window;
    private VulkanSwapchain swapchain;
    private boolean shown;
    private boolean closed;

    VulkanFrameOutput(VulkanFrameGenerationSession source) {
        var missing = DependencyVerifier.firstMissing(VulkanFrameOutput.class, List.of(
            new Check("/org/lwjgl/vulkan/VkQueue.class", "Missing LWJGL Vulkan bindings")));
        if (missing != null) throw new UnsupportedOperationException(missing.errorMessage());
        this.source = source;
        unregister = VulkanWindow.onParentClosing(this::close);
    }

    @Override
    public boolean present(int texture, RenderSize size) {
        if (closed) throw new IllegalStateException("The Vulkan display has closed");
        if (window == null) {
            window = VulkanWindow.open(size);
            swapchain = new VulkanSwapchain(window, source);
        }
        if (!swapchain.present(texture, size, RENDER_BACKEND.getEffectiveVSyncMode().tearFree())) return false;
        if (!shown) {
            window.visible(true);
            shown = true;
        }
        return true;
    }

    @Override
    public void hide() {
        if (shown) {
            window.visible(false);
            shown = false;
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        unregister.run();
        try {
            if (swapchain != null) swapchain.close();
        } finally {
            if (window != null) window.close();
            shown = false;
        }
    }
}
