package com.gtnewhorizons.angelica.vulkan.window;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class VulkanBindingsTest {
    @Test
    void nativeBindingsMustMatchTheLwjglReleaseRegardlessOfBuildMetadata() {
        assertNull(VulkanBindings.versionProblem("3.4.3", "3.4.3+4"));
        assertNull(VulkanBindings.versionProblem(" 3.4.3+3 ", "3.4.3"));
        assertNotNull(VulkanBindings.versionProblem("3.4.2", "3.4.3+4"));
        assertNotNull(VulkanBindings.versionProblem("unknown", "unknown"));
        assertNotNull(VulkanBindings.versionProblem(null, "3.4.3+4"));
    }
}
