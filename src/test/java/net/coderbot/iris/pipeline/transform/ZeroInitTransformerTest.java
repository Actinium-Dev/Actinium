package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ZeroInitTransformerTest {
    @Test
    void initializesGlobalAccumulatorsAndNestedStructsWithSizedArrayMembers() {
        Transformer transformer = transform("""
            const int ROWS = 2;
            struct Sky { vec3 light; bool fog; };
            struct Material { Sky sky; float weights[ROWS][3]; };
            Material surface;
            float scale, explicitScale = 1.0, fallback;
            out vec4 color;
            void main() {
                Material local;
                color = vec4(surface.sky.light + local.sky.light * scale, explicitScale + fallback);
            }
            """);
        transformer.mutateTree(tree -> {
            String row = "float[3](float(0),float(0),float(0))";
            String material = "Material(Sky(vec3(0),bool(0)),float[2][3](" + row + "," + row + "))";
            assertEquals(Map.of("ROWS", "2", "surface", material, "local", material, "scale", "float(0)",
                "explicitScale", "1.0", "fallback", "float(0)", "color", ""), initializers(tree));
            SdlShaderTransformsTest.assertCompiles(GlslTransformUtils.getFormattedShader(tree, "#version 460 core\n"), GL20.GL_FRAGMENT_SHADER);
        });
    }

    @Test
    void leavesQualifiedDeclarationsArraysAndInaccessibleStructsAlone() {
        Transformer transformer = transform("""
            struct Sample { float value; };
            uniform vec4 tint;
            float weights[2];
            void use(float Sample) { Sample value; }
            void main() {
                struct Local { float a; } local;
                struct { float b; } anonymous;
                precise float position;
                bool enabled;
                double intensity;
            }
            """);
        transformer.mutateTree(tree -> assertEquals(Map.of("tint", "", "weights", "", "value", "", "local", "",
            "anonymous", "", "position", "", "enabled", "bool(0)", "intensity", "double(0)"), initializers(tree)));
    }

    private static Transformer transform(String source) {
        Transformer transformer = new Transformer(ShaderParser.parseShader("#version 460 core\n" + source).full());
        ZeroInitTransformer.transform(transformer);
        return transformer;
    }

    private static Map<String, String> initializers(GLSLParser.Translation_unitContext tree) {
        return GlslAstHelpers.collectAll(tree, GLSLParser.Typeless_declarationContext.class).stream()
            .collect(Collectors.toMap(d -> d.IDENTIFIER().getText(), d -> d.initializer() == null ? "" : d.initializer().getText()));
    }
}
