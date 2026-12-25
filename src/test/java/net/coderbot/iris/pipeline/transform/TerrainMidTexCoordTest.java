package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class TerrainMidTexCoordTest {
    @ParameterizedTest
    @ValueSource(strings = {"legacy", "vec2", "vec3", "vec4"})
    void terrainLegacyCoordinatesUseTheDeclaredMidpointAttribute(String type) {
        final int previous = TransformTestSupport.pinGlslVersion(460);
        try {
            final String declaration = type.equals("legacy") ? "" : "attribute " + type + " mc_midTexCoord;";
            final String extraUse = type.equals("legacy") ? "vec2(0.0)" : "mc_midTexCoord.xy";
            final String vertex = "#version 120\n" + declaration + "\n" + """
                varying vec4 midpoint;
                void main() {
                    midpoint = gl_MultiTexCoord3 + vec4(%s, 0.0, 0.0);
                    gl_Position = ftransform();
                }
                """.formatted(extraUse);
            final String fragment = """
                #version 120
                varying vec4 midpoint;
                void main() { gl_FragColor = midpoint; }
                """;
            final String transformed = TransformPatcher.patchCeleritasTerrain(vertex, null, fragment).get(PatchShaderType.VERTEX);
            final Transformer tree = new Transformer(ShaderParser.parseShader(transformed).full());
            assertFalse(tree.containsCall("gl_MultiTexCoord3"), "The removed compatibility input must not survive the terrain transform");
            assertEquals(GLSLLexer.VEC2, tree.findType("mc_midTexCoord"), "The mesh supplies a two-component midpoint attribute");
            final int expected = switch (type) {
                case "vec2" -> GLSLLexer.VEC2;
                case "vec3" -> GLSLLexer.VEC3;
                default -> GLSLLexer.VEC4;
            };
            assertEquals(expected, tree.findType("iris_MidTex"));
            final var compiled = SpirvCompiler.compile(transformed, Shaderc.shaderc_vertex_shader,
                "terrain-midpoint-" + type, SpirvCompiler.Options.vulkanForced460Core(), false);
            assertNotNull(compiled.spirv(), compiled::error);
            memFree(compiled.spirv());
        } finally {
            TransformTestSupport.restoreGlslVersion(previous);
        }
    }
}
