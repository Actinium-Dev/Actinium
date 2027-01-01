package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SamplerlessTextureParsingTest {
    @ParameterizedTest
    @ValueSource(strings = {"texture1D", "itexture1D", "utexture1D", "itexture2D", "utexture2D", "itexture3D", "utexture3D"})
    void arrayShapeAndElementTypeReachSamplerlessReads(String type) {
        final String source = """
            #version 460 core
            #extension GL_EXT_samplerless_texture_functions : require
            layout(local_size_x = 1) in;
            layout(binding = 0) uniform %s[2] sources;
            void main() { textureSize(sources[1], 0); }
            """.formatted(type);
        final var index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        final var argument = index.callsTo("textureSize").get(0).function_call_parameters().assignment_expression(0);
        final var variable = ShaderIndex.variableAt(argument, GlslVulkanPreprocess.imageIdentifier(argument));
        assertNotNull(variable);
        assertEquals(type, variable.type().type_specifier_nonarray().getText());
        assertEquals(List.of(2), variable.dimensions(new ConstantInts(index)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"texture1D", "itexture2D", "utexture3D"})
    void openGlAllowsTheSameNamesAsLocalVariables(String name) {
        final String source = """
            #version 460 core
            layout(local_size_x = 1) in;
            layout(binding = 0, r32i) writeonly uniform iimage2D result;
            void main() { int %1$s = 2; imageStore(result, ivec2(0), ivec4(%1$s)); }
            """.formatted(name);
        final var shader = GlslTransformUtils.parseShader(source);
        assertEquals(0, shader.parser().getNumberOfSyntaxErrors());
        final var index = new ShaderIndex(shader.full(), source);
        final var argument = index.callsTo("ivec4").get(0).function_call_parameters().assignment_expression(0);
        final var variable = ShaderIndex.variableAt(argument, argument.getText());
        assertNotNull(variable);
        assertEquals("int", variable.type().getText());
    }
}
