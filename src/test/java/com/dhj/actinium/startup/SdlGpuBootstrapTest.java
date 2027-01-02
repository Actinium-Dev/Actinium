package com.dhj.actinium.startup;

import com.dhj.actinium.startup.SdlGpuBootstrap.StartupSettings;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions.Choice;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.AdvancedSettings;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.MacVulkanDriverChoice;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SdlGpuBootstrapTest {
    @Test
    void applyingAnyGraphicsSettingRequiresRestartUntilTheStartupValueIsRestored() {
        List<Consumer<AdvancedSettings>> changes = List.of(
            options -> options.renderBackend = Choice.SDL_GPU,
            options -> options.renderBackend = Choice.VULKAN,
            options -> options.metalPresenter = false,
            options -> options.renderBackendDriver = "vulkan",
            options -> options.macVulkanDriver = MacVulkanDriverChoice.MOLTENVK,
            options -> options.glVersion = 45,
            options -> options.sdlGpuFramesInFlight = 1,
            options -> options.sdlGpuPresenterThread = false,
            options -> options.sdlGpuInitializeFragmentOutputs = true,
            options -> options.sdlGpuPrecisePosition = false
        );

        for (Consumer<AdvancedSettings> apply : changes) {
            AdvancedSettings options = new AdvancedSettings();
            StartupSettings startup = StartupSettings.capture(options);
            assertFalse(startup.differsFrom(options));

            apply.accept(options);
            assertTrue(startup.differsFrom(options), () -> "Changed settings: " + StartupSettings.capture(options));
            assertFalse(startup.differsFrom(new AdvancedSettings()));
        }
    }

    @Test
    void vulkanProbeCanFallBackToSdlUnlessTheLauncherDisablesIt() {
        assertTrue(BackendOptions.vulkanRequested(null, Choice.VULKAN));
        assertTrue(BackendOptions.sdlGpuRequested(null, null, Choice.VULKAN));
        assertFalse(BackendOptions.sdlGpuRequested(false, null, Choice.VULKAN));
        assertTrue(BackendOptions.vulkanRequested(true, Choice.OPENGL));
        assertTrue(BackendOptions.sdlGpuRequested(null, true, Choice.OPENGL));
        assertFalse(BackendOptions.vulkanRequested(false, Choice.VULKAN));
        assertTrue(BackendOptions.sdlGpuRequested(null, false, Choice.VULKAN));
        assertFalse(BackendOptions.sdlGpuRequested(null, null, Choice.OPENGL));
    }
}
