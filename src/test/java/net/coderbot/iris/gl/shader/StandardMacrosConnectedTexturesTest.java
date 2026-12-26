package net.coderbot.iris.gl.shader;

import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StandardMacrosConnectedTexturesTest {
    @ParameterizedTest
    @CsvSource({
        "true,  true,  connected_textures",
        "true,  false, base_textures",
        "false, true,  base_textures",
        "false, false, base_textures"
    })
    void preprocessesThePackAccordingToConnectedTexturesAndIrisCompatibility(boolean defineIsIris,
            boolean connectedTextures, String expected) {
        final var defines = new ArrayList<StringPair>();
        StandardMacros.addIrisCompatibilityDefines(defines, defineIsIris, connectedTextures);
        final String source = """
            #ifdef IRIS_HAS_CONNECTED_TEXTURES
            connected_textures
            #else
            base_textures
            #endif
            """;
        assertEquals(expected, JcppProcessor.glslPreprocessSource(source, defines).trim());
    }
}
