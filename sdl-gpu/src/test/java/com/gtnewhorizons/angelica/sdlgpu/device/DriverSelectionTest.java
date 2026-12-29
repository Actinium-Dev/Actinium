package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizons.angelica.sdlgpu.device.Device.Attempt;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.Platform;

import java.util.List;

import static com.gtnewhorizons.angelica.sdlgpu.device.Device.attempts;
import static com.gtnewhorizons.angelica.sdlgpu.device.Device.driverCandidates;
import static com.gtnewhorizons.angelica.sdlgpu.device.Device.metalNeedsNewerSdl;
import static com.gtnewhorizons.angelica.sdlgpu.device.Device.metalNeedsPresentFenceWorkaround;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLVersion.SDL_VERSIONNUM;

class DriverSelectionTest {

    @Test
    void autoUsesThePlatformOrder() {
        assertArrayEquals(new String[] { "metal", "vulkan" }, driverCandidates("", Platform.MACOSX));
        assertArrayEquals(new String[] { "vulkan", "direct3d12" }, driverCandidates("", Platform.WINDOWS));
        assertArrayEquals(new String[] { "vulkan" }, driverCandidates("", Platform.LINUX));
    }

    @Test
    void requestedDriverGoesFirstWithoutDuplicates() {
        assertArrayEquals(new String[] { "vulkan", "metal" }, driverCandidates("vulkan", Platform.MACOSX));
        assertArrayEquals(new String[] { "direct3d12", "vulkan" }, driverCandidates("direct3d12", Platform.WINDOWS));
        assertArrayEquals(new String[] { "vulkan" }, driverCandidates("vulkan", Platform.LINUX));
        assertArrayEquals(new String[] { "Vulkan", "direct3d12" }, driverCandidates("Vulkan", Platform.WINDOWS));
    }

    @Test
    void unsupportedDriverStillFallsBack() {
        assertArrayEquals(new String[] { "metal", "vulkan", "direct3d12" }, driverCandidates("metal", Platform.WINDOWS));
        assertArrayEquals(new String[] { "bogus", "vulkan" }, driverCandidates("bogus", Platform.LINUX));
    }

    @Test
    void vulkanRetriesWithoutClippingBeforeDroppingStorageWrites() {
        List<Attempt> all = attempts("Vulkan", true);
        assertEquals(new Attempt(true, true, true, true, true), all.getFirst());
        assertEquals(new Attempt(true, true, true, true, false),
            all.stream().filter(a -> !a.zeroInitializeWorkgroupMemory()).findFirst().orElseThrow());
        assertEquals(new Attempt(true, true, true, false, true),
            all.stream().filter(a -> !a.multiDrawIndirect()).findFirst().orElseThrow());
        assertEquals(List.of(new Attempt(true, true, false, false, false), new Attempt(true, false, false, false, false),
            new Attempt(false, true, false, false, false), new Attempt(false, false, false, false, false)),
            all.stream().filter(a -> !a.shaderDrawParameters()).toList());
        assertEquals(all.stream().filter(attempt -> !attempt.clipDistance()).toList(), attempts("vulkan", false));
    }

    @Test
    void nonVulkanDriversOnlyTryTheRequestedClipMode() {
        assertEquals(List.of(new Attempt(false, true, false, false, false)), attempts("metal", true));
        assertEquals(List.of(new Attempt(false, false, false, false, false)), attempts("direct3d12", false));
    }

    @Test
    void explicitVulkanLoaderManifestsTakePrecedenceOverTheSelectedIcd() {
        assertTrue(Device.canSetIcd(null, ""));
        assertTrue(Device.canSetIcd("", null));
        assertFalse(Device.canSetIcd("/custom/driver.json", null));
        assertFalse(Device.canSetIcd(null, "/legacy/driver.json"));
    }

    @Test
    void metalBelow346FallsBack() {
        assertTrue(metalNeedsNewerSdl("metal", SDL_VERSIONNUM(3, 4, 5)));
        assertFalse(metalNeedsNewerSdl("metal", SDL_VERSIONNUM(3, 4, 6)));
        assertFalse(metalNeedsNewerSdl("metal", SDL_VERSIONNUM(3, 5, 0)));
    }

    @Test
    void otherDriversIgnoreTheMetalFloor() {
        assertFalse(metalNeedsNewerSdl("vulkan", SDL_VERSIONNUM(3, 4, 5)));
        assertFalse(metalNeedsNewerSdl("direct3d12", SDL_VERSIONNUM(3, 0, 0)));
    }

    @Test
    void retainsPresentFencesOnlyOnMetalBeforeSdlFixedFenceRelease() {
        assertTrue(metalNeedsPresentFenceWorkaround("metal", SDL_VERSIONNUM(3, 4, 16)));
        assertFalse(metalNeedsPresentFenceWorkaround("metal", SDL_VERSIONNUM(3, 4, 18)));
        assertFalse(metalNeedsPresentFenceWorkaround("vulkan", SDL_VERSIONNUM(3, 4, 16)));
        assertFalse(metalNeedsPresentFenceWorkaround("direct3d12", SDL_VERSIONNUM(3, 4, 16)));
    }
}
