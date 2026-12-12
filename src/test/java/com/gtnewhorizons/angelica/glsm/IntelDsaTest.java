package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntelDsaTest {
    @Test
    void onlyIntelOnWindowsRequiresBindBasedAccess() {
        assertTrue(RenderSystem.disableDsaForDriver(Vendor.INTEL, "Windows 11"));
        assertFalse(RenderSystem.disableDsaForDriver(Vendor.INTEL, "Linux"));
        assertFalse(RenderSystem.disableDsaForDriver(Vendor.INTEL, "Darwin"));
        assertFalse(RenderSystem.disableDsaForDriver(Vendor.NVIDIA, "Windows 11"));
    }
}
