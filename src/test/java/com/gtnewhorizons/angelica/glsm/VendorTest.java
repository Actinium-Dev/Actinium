package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VendorTest {
    @ParameterizedTest
    @CsvSource({
        "NVIDIA Corporation, NVIDIA",
        "Intel Corporation, INTEL",
        "Imagination Technologies, IMAGINATION",
        "Unknown Corporation, UNKNOWN",
        "ATI Technologies Inc., AMD",
        "ATI, AMD",
        "Advanced Micro Devices (ATI), AMD",
        "AMD, AMD",
        "Qualcomm Adreno, QUALCOMM",
        "Mesa, MESA",
        "'', UNKNOWN"
    })
    void identifiesDriverVendor(String vendor, Vendor expected) {
        assertEquals(expected, Vendor.getVendor(vendor.toLowerCase(Locale.ROOT)));
    }
}
