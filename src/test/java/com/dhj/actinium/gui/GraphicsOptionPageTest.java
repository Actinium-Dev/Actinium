package com.dhj.actinium.gui;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions.Choice;
import dhj.embeddedt.embeddium.api.options.control.CyclingControl;
import dhj.embeddedt.embeddium.api.options.structure.OptionFlag;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.MacVulkanDriverChoice;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.SdlGpuDriver;
import net.minecraft.util.Util;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphicsOptionPageTest {
    @Test
    void unavailableVulkanCanBeSwitchedOffAfterRemovingTheAddon() {
        assertEquals(List.of(Choice.OPENGL, Choice.SDL_GPU),
                List.of(GraphicsOptionPage.offeredBackends(true, false, null, null, Choice.SDL_GPU)));
        assertEquals(List.of(Choice.OPENGL, Choice.SDL_GPU, Choice.VULKAN),
                List.of(GraphicsOptionPage.offeredBackends(true, false, null, null, Choice.VULKAN)));
        assertEquals(List.of(Choice.OPENGL, Choice.VULKAN),
                List.of(GraphicsOptionPage.offeredBackends(false, true, null, null, Choice.OPENGL)));
        assertEquals(List.of(Choice.OPENGL),
                List.of(GraphicsOptionPage.offeredBackends(false, true, null, false, Choice.OPENGL)));
    }

    @Test
    void launcherOverridesOnlyRemoveChoicesTheyPreventAtStartup() {
        assertEquals(List.of(Choice.OPENGL, Choice.VULKAN),
                List.of(GraphicsOptionPage.offeredBackends(true, true, false, null, Choice.SDL_GPU)));
        assertEquals(List.of(Choice.SDL_GPU, Choice.VULKAN),
                List.of(GraphicsOptionPage.offeredBackends(true, true, true, null, Choice.OPENGL)));
        assertEquals(List.of(Choice.OPENGL, Choice.SDL_GPU),
                List.of(GraphicsOptionPage.offeredBackends(true, true, null, false, Choice.VULKAN)));
        assertEquals(List.of(Choice.OPENGL),
                List.of(GraphicsOptionPage.offeredBackends(true, true, false, false, Choice.VULKAN)));
        assertEquals(List.of(Choice.VULKAN),
                List.of(GraphicsOptionPage.offeredBackends(true, false, true, true, Choice.OPENGL)));
    }

    @Test
    void unsupportedMacShowsAutoWithoutOverwritingTheSavedDriver() {
        SodiumGameOptions options = new SodiumGameOptions();
        options.advanced.macVulkanDriver = MacVulkanDriverChoice.KOSMICKRISP;
        var option = GraphicsOptionPage.macVulkanChoice(options, null, false, false);
        assertEquals(MacVulkanDriverChoice.AUTO, option.getValue());
        var control = (CyclingControl<MacVulkanDriverChoice>) option.getControl();
        assertEquals(List.of(MacVulkanDriverChoice.AUTO, MacVulkanDriverChoice.MOLTENVK), List.of(control.getAllowedValues()));
        option.applyChanges();
        assertEquals(MacVulkanDriverChoice.KOSMICKRISP, options.advanced.macVulkanDriver);
    }

    @Test
    void macVulkanChoiceCommitsOnlyOnApplyAndRespectsStartupOverrides() {
        SodiumGameOptions options = new SodiumGameOptions();
        var option = GraphicsOptionPage.macVulkanChoice(options, null, false, true);
        assertTrue(option.isAvailable());
        assertTrue(option.getFlags().contains(OptionFlag.REQUIRES_GAME_RESTART));
        option.setValue(MacVulkanDriverChoice.KOSMICKRISP);
        assertEquals(MacVulkanDriverChoice.AUTO, options.advanced.macVulkanDriver);
        option.applyChanges();
        assertEquals(MacVulkanDriverChoice.KOSMICKRISP, options.advanced.macVulkanDriver);
        assertFalse(GraphicsOptionPage.macVulkanChoice(options, null, true, true).isAvailable());
        assertFalse(GraphicsOptionPage.macVulkanChoice(options, "missing SDL", false, true).isAvailable());
    }

    @Test
    void driverChoicesIncludeCommonDriversAndPermitNativeDriversOnlyOnTheirPlatforms() {
        List<SdlGpuDriver> windows = List.of(GraphicsOptionPage.allowedDrivers(Util.EnumOS.WINDOWS));
        List<SdlGpuDriver> mac = List.of(GraphicsOptionPage.allowedDrivers(Util.EnumOS.OSX));
        List<SdlGpuDriver> linux = List.of(GraphicsOptionPage.allowedDrivers(Util.EnumOS.LINUX));

        for (List<SdlGpuDriver> choices : List.of(windows, mac, linux)) {
            assertTrue(choices.containsAll(List.of(SdlGpuDriver.AUTO, SdlGpuDriver.VULKAN)));
        }
        assertTrue(windows.contains(SdlGpuDriver.DIRECT3D12));
        assertFalse(windows.contains(SdlGpuDriver.METAL));
        assertTrue(mac.contains(SdlGpuDriver.METAL));
        assertFalse(mac.contains(SdlGpuDriver.DIRECT3D12));
        assertFalse(linux.contains(SdlGpuDriver.DIRECT3D12));
        assertFalse(linux.contains(SdlGpuDriver.METAL));
    }
}
