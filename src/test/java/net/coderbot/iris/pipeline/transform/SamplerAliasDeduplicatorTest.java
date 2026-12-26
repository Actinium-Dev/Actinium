package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerAliasDeduplicatorTest {
    @ParameterizedTest
    @ValueSource(strings = {
        "vec4 shade() { vec4 tex = texture(gtexture, vec2(0.5)); return tex; }",
        "vec4 sampleColor(vec4 tex) { return tex + texture(gtexture, vec2(0.5)); } vec4 shade() { return sampleColor(vec4(1.0)); }"
    })
    void keepsOneBindableSamplerAcrossStagesWithShadowedCanonicalName(String body) {
        Transformer vertex = parse("uniform sampler2D tex; void main() { gl_Position = texture(tex, vec2(0.5)); }");
        Transformer fragment = parse("uniform sampler2D gtexture; out vec4 color; " + body + " void main() { color = shade(); }");
        SamplerAliasDeduplicator.transformGrouped(Map.of(PatchShaderType.VERTEX, vertex, PatchShaderType.FRAGMENT, fragment), null);
        assertEquals(GLSLLexer.SAMPLER2D, vertex.findType("tex"));
        assertEquals(GLSLLexer.SAMPLER2D, fragment.findType("tex"));
        assertEquals(0, fragment.findType("gtexture"));
        fragment.mutateTree(tree -> SdlShaderTransformsTest.assertCompiles(
            GlslTransformUtils.getFormattedShader(tree, "#version 460 core\n"), GL20.GL_FRAGMENT_SHADER));
    }

    @Test
    void preservesDifferentSamplerTypesInTheSameGroup() {
        Transformer fragment = parse("uniform sampler2D tex; uniform usampler2D gtexture; out vec4 color;"
            + "void main() { color = texture(tex, vec2(0.0)) + vec4(texture(gtexture, vec2(0.0))); }");
        SamplerAliasDeduplicator.transformGrouped(Map.of(PatchShaderType.FRAGMENT, fragment), null);
        assertEquals(GLSLLexer.USAMPLER2D, fragment.findType("gtexture"));
        assertEquals(GLSLLexer.SAMPLER2D, fragment.findType("tex"));
    }

    @Test
    void keepsAParameterThatShadowsTheSourceUniform() {
        Transformer fragment = parse("uniform sampler2D gtexture; out vec4 color;"
            + "vec4 tint(vec4 gtexture) { return gtexture * 0.5; }"
            + "void main() { color = tint(texture(gtexture, vec2(0.0))); }");
        SamplerAliasDeduplicator.transformGrouped(Map.of(PatchShaderType.FRAGMENT, fragment), null);
        assertEquals(GLSLLexer.SAMPLER2D, fragment.findType("tex"));
        assertEquals(0, fragment.findType("gtexture"));
        fragment.mutateTree(tree -> SdlShaderTransformsTest.assertCompiles(
            GlslTransformUtils.getFormattedShader(tree, "#version 460 core\n"), GL20.GL_FRAGMENT_SHADER));
    }

    @Test
    void nestedLocalsAndStructMembersKeepTheirOriginalBindings() {
        Transformer fragment = parse("""
            uniform sampler2D tex;
            uniform sampler2D gtexture;
            struct Shade { vec4 tex; vec4 gtexture; };
            out vec4 color;
            void main() {
                vec4 iris_local_gtexture = vec4(1.0);
                Shade shade = Shade(iris_local_gtexture, vec4(2.0));
                for (int tex = 0; tex < 1; ++tex) {
                    vec4 gtexture = texture(gtexture, vec2(float(tex)));
                    color = shade.tex + shade.gtexture + gtexture;
                }
                color += texture(tex, vec2(0.0)) + texture(gtexture, vec2(1.0));
            }
            """);
        SamplerAliasDeduplicator.transformGrouped(Map.of(PatchShaderType.FRAGMENT, fragment), null);
        fragment.mutateTree(tree -> {
            var lookups = GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class).stream()
                .filter(call -> "texture".equals(GlslAstHelpers.extractCallName(call)))
                .map(GLSLParser.Postfix_expressionContext::getText).toList();
            assertEquals(List.of("texture(tex,vec2(float(iris_local_tex)))", "texture(tex,vec2(0.0))",
                "texture(tex,vec2(1.0))"), lookups);
            assertEquals(List.of("tex", "gtexture"), GlslAstHelpers.collectAll(tree, GLSLParser.Field_selectionContext.class).stream()
                .map(GLSLParser.Field_selectionContext::getText).toList());
            var renamed = GlslAstHelpers.collectAll(tree, GLSLParser.Typeless_declarationContext.class).stream()
                .map(declarator -> declarator.IDENTIFIER().getText()).toList();
            assertTrue(renamed.containsAll(List.of("iris_local_tex", "iris_local_gtexture", "iris_local_gtexture_1")));
            SdlShaderTransformsTest.assertCompiles(GlslTransformUtils.getFormattedShader(tree, "#version 460 core\n"), GL20.GL_FRAGMENT_SHADER);
        });
    }

    @Test
    void aDifferentStageLocalDoesNotBlockTheCanonicalName() {
        Transformer vertex = parse("uniform sampler2D gtexture; void main() { gl_Position = texture(gtexture, vec2(0.0)); }");
        Transformer fragment = parse("out vec4 color; void main() { vec4 tex = vec4(1.0); color = tex; }");
        SamplerAliasDeduplicator.transformGrouped(Map.of(PatchShaderType.VERTEX, vertex, PatchShaderType.FRAGMENT, fragment), null);
        assertEquals(GLSLLexer.SAMPLER2D, vertex.findType("tex"));
        fragment.mutateTree(tree -> assertEquals("tex", GlslAstHelpers.collectAll(tree, GLSLParser.Variable_identifierContext.class)
            .getLast().getText()));
    }

    @ParameterizedTest
    @CsvSource({"tex,gtexture", "depthtex0,gdepthtex", "dhDepthTex0,dhDepthTex"})
    void mergesAliasesAcrossStagesAndPreservesIndependentSamplers(String canonical, String alias) {
        Transformer vertex = parse("uniform sampler2D " + alias + ";\n"
            + "void main() { gl_Position = texture(" + alias + ", vec2(0.5)); }");
        Transformer fragment = parse("uniform sampler2D " + canonical + ";\n"
            + "uniform sampler2D " + alias + ";\n"
            + "uniform sampler2D customSampler;\n"
            + "out vec4 color;\nvoid main() { color = texture(" + alias + ", vec2(0.5))"
            + " + texture(" + canonical + ", vec2(0.5)) + texture(customSampler, vec2(0.5)); }");
        Map<PatchShaderType, Transformer> stages = new EnumMap<>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, vertex);
        stages.put(PatchShaderType.FRAGMENT, fragment);

        SamplerAliasDeduplicator.transformGrouped(stages, null);

        for (Transformer stage : stages.values()) {
            assertEquals(GLSLLexer.SAMPLER2D, stage.findType(canonical));
            assertEquals(0, stage.findType(alias));
            assertFalse(stage.hasVariable(alias));
            assertTrue(stage.hasVariable(canonical));
            stage.mutateTree(tree -> {
                Transformer reparsed = parse(GlslTransformUtils.getFormattedShader(tree, ""));
                assertEquals(GLSLLexer.SAMPLER2D, reparsed.findType(canonical));
                assertEquals(0, reparsed.findType(alias));
            });
        }
        assertEquals(GLSLLexer.SAMPLER2D, fragment.findType("customSampler"));
        assertTrue(fragment.hasVariable("customSampler"));
    }

    private static Transformer parse(String source) {
        return new Transformer(ShaderParser.parseShader(source).full());
    }
}
