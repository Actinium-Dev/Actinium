package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.gpu.display.BackendDrawable;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import org.lwjgl.opengl.ContextGL;

final class VulkanDrawable extends BackendDrawable {
    private final VulkanSession session;

    VulkanDrawable(VulkanSession session) {
        this.session = session;
    }

    @Override
    public ContextGL createSharedContext() {
        ContextGL token = super.createSharedContext();
        session.sharedContextCreated();
        return token;
    }
}
