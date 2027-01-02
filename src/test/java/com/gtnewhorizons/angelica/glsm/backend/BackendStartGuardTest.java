package com.gtnewhorizons.angelica.glsm.backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendStartGuardTest {

    @TempDir
    Path dir;

    private boolean boot() {
        return boot(1);
    }

    private boolean boot(int revision) {
        return BackendStartGuard.SDL_GPU.beginUntilVerified(dir.toFile(), true, false, revision, "");
    }

    private File marker() {
        return dir.resolve("sdlgpu-starting").toFile();
    }

    @Test
    void vulkanMustReachTheFirstScreenOnEveryLaunchIndependentlyOfSdl() {
        BackendStartGuard vulkan = BackendStartGuard.VULKAN;
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(vulkan.beginUntilFirstScreen(dir.toFile(), true, false));
            vulkan.arm();
            vulkan.latch();
        }
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(vulkan.beginUntilFirstScreen(dir.toFile(), true, false));
            vulkan.arm();
            assertFalse(boot());
            BackendStartGuard.SDL_GPU.arm();
            BackendStartGuard.SDL_GPU.latch();
        }
        assertTrue(vulkan.beginUntilFirstScreen(dir.toFile(), true, false));
        assertFalse(boot());
        assertFalse(vulkan.beginUntilFirstScreen(dir.toFile(), true, false));
    }

    @Test
    void bootsThatReachTheBackendNeverCountAsStrikes() {
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(boot());
            BackendStartGuard.SDL_GPU.arm();
            BackendStartGuard.SDL_GPU.disarm();
        }
        assertFalse(boot());
    }

    @Test
    void thirdDeathInTheDeviceWindowResets() {
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(boot());
            BackendStartGuard.SDL_GPU.arm();
        }
        assertTrue(boot());
        assertTrue(BackendStartGuard.SDL_GPU.tripped());
        assertFalse(marker().exists());
    }

    @Test
    void latchStopsArmingUntilTheRequirementsRevisionChanges() {
        assertFalse(boot());
        BackendStartGuard.SDL_GPU.arm();
        BackendStartGuard.SDL_GPU.disarm();
        BackendStartGuard.SDL_GPU.latch();
        assertFalse(boot());
        BackendStartGuard.SDL_GPU.arm();
        assertFalse(marker().exists());

        assertFalse(boot(2));
        BackendStartGuard.SDL_GPU.arm();
        assertTrue(marker().isFile());
    }
}
