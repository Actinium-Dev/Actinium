package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UscaledRetypeTest {

    private static final String VS = """
        #version 330 core
        layout(location = 0) in vec2 a_TexCoord;
        layout(location = 1) in vec3 at_midBlock;
        out vec2 v_uv;
        void main() {
            v_uv = a_TexCoord * 0.5;
            gl_Position = vec4(at_midBlock, 1.0);
        }
        """;

    private static void assertConversion(String source, String name, String inputType, String initializer) {
        assertNotNull(source);
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        final var declarations = index.globalDeclarations().stream()
            .map(declaration -> declaration.init_declarator_list().single_declaration()).toList();
        final var input = declarations.stream()
            .filter(d -> (name + "_i").equals(d.typeless_declaration().IDENTIFIER().getText())).findFirst().orElseThrow();
        assertTrue(ShaderIndex.hasStorageQualifier(input.fully_specified_type().type_qualifier(), "in"), source);
        assertEquals(inputType, input.fully_specified_type().type_specifier().getText(), source);
        final var shadow = declarations.get(declarations.indexOf(input) + 1).typeless_declaration();
        assertEquals(name, shadow.IDENTIFIER().getText(), source);
        assertEquals(initializer, shadow.initializer().getText(), source);
    }

    @Test
    void unsignedExactWidthRetypesAndConverts() {
        final String out = UscaledRetype.retype(VS, List.of(new UscaledRetype.Attrib("a_TexCoord", 0, 2, 2, false)));
        assertConversion(out, "a_TexCoord", "uvec2", "vec2(a_TexCoord_i)");
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(out), out);
        assertEquals(2, index.occurrences("a_TexCoord").size(), out);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "signed promoted width swizzles down|4|ivec4|vec3(at_midBlock_i.xyz)",
        "narrower bound width pads with GL attribute defaults|2|ivec2|vec3(vec2(at_midBlock_i),0.0)"
    })
    void signedRetypeAdaptsToTheBoundWidth(String label, int boundWidth, String inputType, String conversion) {
        final String out = UscaledRetype.retype(VS, List.of(new UscaledRetype.Attrib("at_midBlock", 0, 3, boundWidth, true)));
        assertConversion(out, "at_midBlock", inputType, conversion);
    }

    @Test
    void multipleAttributesConvertTogether() {
        final String out = UscaledRetype.retype(VS, List.of(
            new UscaledRetype.Attrib("a_TexCoord", 0, 2, 2, false),
            new UscaledRetype.Attrib("at_midBlock", 0, 3, 4, true)));
        assertConversion(out, "a_TexCoord", "uvec2", "vec2(a_TexCoord_i)");
        assertConversion(out, "at_midBlock", "ivec4", "vec3(at_midBlock_i.xyz)");
    }

    @Test
    void emptyRequestIsIdentity() {
        assertEquals(VS, UscaledRetype.retype(VS, List.of()));
    }

    @Test
    void missingAttributeFails() {
        assertNull(UscaledRetype.retype(VS, List.of(new UscaledRetype.Attrib("not_present", 0, 2, 2, false))));
    }

    @Test
    void vec4FromShort2PadsZeroThenOne() {
        final String src = """
            #version 330 core
            layout(location = 3) in vec4 iris_MultiTexCoord1;
            void main() { gl_Position = iris_MultiTexCoord1; }
            """;
        final String out = UscaledRetype.retype(src, List.of(new UscaledRetype.Attrib("iris_MultiTexCoord1", 0, 4, 2, true)));
        assertConversion(out, "iris_MultiTexCoord1", "ivec2", "vec4(vec2(iris_MultiTexCoord1_i),0.0,1.0)");
    }

    @Test
    void shadowIsInitializedBeforeAConsumingGlobalInitializer() {
        final String src = """
            #version 330 core
            in vec2 mc_midTexCoord;
            vec4 iris_MidTex = vec4(mc_midTexCoord.xy * 3.0517578E-5, 0.0, 1.0);
            void main() { gl_Position = iris_MidTex; }
            """;
        final String out = UscaledRetype.retype(src, List.of(new UscaledRetype.Attrib("mc_midTexCoord", 0, 2, 2, false)));
        assertConversion(out, "mc_midTexCoord", "uvec2", "vec2(mc_midTexCoord_i)");
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(out), out);
        assertEquals(List.of("mc_midTexCoord_i", "mc_midTexCoord", "iris_MidTex"), index.globalDeclarations().stream()
            .map(d -> d.init_declarator_list().single_declaration().typeless_declaration().IDENTIFIER().getText()).toList());
    }

    @Test
    void uniformOfSameNameIsNotRetyped() {
        final String src = """
            #version 330 core
            uniform vec2 a_TexCoord;
            void main() { gl_Position = vec4(a_TexCoord, 0.0, 1.0); }
            """;
        assertNull(UscaledRetype.retype(src, List.of(new UscaledRetype.Attrib("a_TexCoord", 0, 2, 2, false))));
    }

    @Test
    void retypesADeclarationGuardedByIfdefAfterPreprocessing() {
        final String src = """
            #version 460 core
            #define USE_VERTEX_COMPRESSION
            #ifdef USE_VERTEX_COMPRESSION
            in uvec4 a_PosId;
            in vec2 a_TexCoord;
            #else
            in vec3 a_PosId;
            in vec2 a_TexCoord;
            #endif
            out vec2 v_uv;
            void main() {
                v_uv = a_TexCoord * 3.0517578E-5;
                gl_Position = vec4(vec3(a_PosId.xyz), 1.0);
            }
            """;
        assertNull(UscaledRetype.retype(src, List.of(new UscaledRetype.Attrib("a_TexCoord", 0, 2, 2, false))), "the raw AST cannot see inside #ifdef; this is why the variant path preprocesses first");

        final String pre = SpirvCompiler.preprocess(src, Shaderc.shaderc_vertex_shader, "test", SpirvCompiler.Options.vulkanForced460Core());
        assertNotNull(pre, "shaderc preprocessing must succeed");
        final String out = UscaledRetype.retype(pre, List.of(new UscaledRetype.Attrib("a_TexCoord", 0, 2, 2, false)));
        assertConversion(out, "a_TexCoord", "uvec2", "vec2(a_TexCoord_i)");
    }
}
