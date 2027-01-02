package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.gpu.CapabilityNames;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class VulkanCapabilityNames {

    private static final List<String> EXTENSIONS = CapabilityNames.extensions("GL_ARB_multi_draw_indirect", "GL_ARB_timer_query", "GL_ARB_texture_buffer_object", "GL_EXT_texture_buffer_object");

    private static final List<String> BC_EXTENSIONS;
    private static final Set<String> ALL = CapabilityNames.withVersions(EXTENSIONS);
    private static final Set<String> ALL_WITH_BC;

    static {
        final List<String> names = new ArrayList<>(EXTENSIONS);
        names.add("GL_EXT_texture_compression_s3tc");
        names.add("GL_ARB_texture_compression_rgtc");
        names.add("GL_ARB_texture_compression_bptc");
        BC_EXTENSIONS = List.copyOf(names);
        ALL_WITH_BC = CapabilityNames.withVersions(BC_EXTENSIONS);
    }

    static List<String> extensions(VkCaps caps) {
        return caps.has(DeviceFeature.TEXTURE_COMPRESSION_BC) ? BC_EXTENSIONS : EXTENSIONS;
    }

    public static Set<String> all(VkCaps caps) {
        return caps.has(DeviceFeature.TEXTURE_COMPRESSION_BC) ? ALL_WITH_BC : ALL;
    }

    private VulkanCapabilityNames() {}
}
