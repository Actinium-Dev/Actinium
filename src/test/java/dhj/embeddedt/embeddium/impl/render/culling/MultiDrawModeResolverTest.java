package dhj.embeddedt.embeddium.impl.render.culling;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MultiDrawModeResolverTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            AMD               | AMD Radeon RX 6800   | 4.6 (Core Profile) Mesa 26.3.1 | true  | INDIRECT
            X.Org             | AMD Radeon radeonsi  | 4.5 (Core Profile) Mesa 20.3.5 | true  | INDIRECT
            AMD               | AMD Radeon RX 6800   | 4.6 (Core Profile) Mesa 26.3.1 | false | DIRECT
            ATI Technologies  | AMD Radeon RX 6800   | 4.6.0 Core Profile Context    | true  | DIRECT
            Intel Corporation | Mesa Intel Arc A770  | 4.6 (Core Profile) Mesa 26.3.1 | true  | DIRECT
            NVIDIA Corporation| NVIDIA GeForce       | 4.6.0 NVIDIA 580.95.05        | true  | DIRECT
            """)
    void choosesAutoForDriver(String vendor, String renderer, String version, boolean supported, MultiDrawMode expected) {
        var hardware = HardwareSnapshot.builder().glVendor(vendor).glRenderer(renderer).glVersion(version).build();
        assertEquals(expected, MultiDrawModeResolver.resolve(MultiDrawMode.AUTO, false, supported, false, hardware));
    }

    @ParameterizedTest
    @CsvSource({
            "AUTO,       true,  INDIRECT",
            "AUTO,       false, DIRECT",
            "DIRECT,     true,  DIRECT",
            "INDIVIDUAL, true,  INDIVIDUAL"
    })
    void usesBackendPreferenceOnlyForSupportedAutomaticDraws(MultiDrawMode requested, boolean supported,
            MultiDrawMode expected) {
        assertEquals(expected, MultiDrawModeResolver.resolve(requested, false, supported, true, null));
    }

    @ParameterizedTest
    @CsvSource({
            "AUTO,       true,  false, INDIRECT",
            "DIRECT,     true,  false, INDIRECT",
            "INDIVIDUAL, true,  false, INDIRECT",
            "INDIRECT,   false, false, DIRECT",
            "INDIRECT,   false, true,  INDIRECT",
            "INDIVIDUAL, false, true,  INDIVIDUAL",
            "DIRECT,     false, true,  DIRECT"
    })
    void appliesBackendRequirementAndManualSelection(MultiDrawMode requested, boolean required, boolean supported,
            MultiDrawMode expected) {
        var hardware = HardwareSnapshot.builder().glVendor("AMD").glVersion("4.6 Mesa 26.3.1").build();
        assertEquals(expected, MultiDrawModeResolver.resolve(requested, required, supported, false, hardware));
    }
}
