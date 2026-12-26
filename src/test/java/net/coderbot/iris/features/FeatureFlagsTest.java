package net.coderbot.iris.features;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FeatureFlagsTest {
    @Test
    void missingRequirementsKeepTheirOriginalSpellingAndOrder() {
        List<String> required = List.of("PACK_CUSTOM_LIGHTS", "FADE_VARIABLE", "Custom_Fog");
        assertEquals(List.of("PACK_CUSTOM_LIGHTS", "Custom_Fog"), FeatureFlags.missingFeatures(required));
    }
}
