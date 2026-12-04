package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TemplateAtlasInputGateTest {
    private int previousGlslVersion;

    @BeforeEach
    void initializeVersion() {
        previousGlslVersion = RenderSystem.getMaxGlslVersion();
        RenderSystem.initializeGlslCapabilityForTesting(430);
    }

    @AfterEach
    void restoreVersion() {
        RenderSystem.initializeGlslCapabilityForTesting(previousGlslVersion);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "layout(location=15) in vec4 customInput;",
        "layout(location=14) in mat2 customInput;",
        "layout(location=14) in vec4 customInput[2];",
        "layout(location=2) in vec2 customInput;"
    })
    void occupiedOrRawUvInputsRejectOnlyTheAtlasVariant(String input) {
        final String vertex = "#version 430\n" + input + "\nvoid main() { gl_Position = ftransform(); }";
        final String fragment = "#version 430\nvoid main() { gl_FragData[0] = vec4(1.0); }";
        assertDoesNotThrow(() -> TransformPatcher.patchAttributesInstanced(vertex, null, null, null,
            fragment, InputAvailability.of(true, true), Instancing.TEMPLATE));
        assertThrows(IllegalStateException.class, () -> TransformPatcher.patchAttributesInstanced(vertex, null, null, null,
            fragment, InputAvailability.of(true, true), Instancing.TEMPLATE_ATLAS));
    }
}
