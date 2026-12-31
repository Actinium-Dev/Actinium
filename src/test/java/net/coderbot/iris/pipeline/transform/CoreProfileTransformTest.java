package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters.LineMode;
import net.coderbot.iris.shaderpack.ProgramSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.Map;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class CoreProfileTransformTest {
    private static final String VERTEX = """
        #version 430 core
        in vec3 vaPosition, vaNormal;
        in vec4 vaColor;
        layout(location=2) in vec2 vaUV0;
        in ivec2 vaUV1, vaUV2;
        uniform mat4 projectionMatrix, modelViewMatrix, textureMatrix;
        uniform mat4 modelViewMatrixInverse, projectionMatrixInverse;
        uniform mat3 normalMatrix;
        uniform vec3 chunkOffset;
        out vec4 tint;
        vec2 fetchLight() { return vec2(vaUV2); }
        vec2 light = fetchLight();
        void main() {
            vec4 pos = vec4(vaPosition + chunkOffset, 1.0);
            vec4 uv = textureMatrix * vec4(vaUV0, 0.0, 1.0);
            vec3 n = normalMatrix * vaNormal;
            gl_Position = projectionMatrix * modelViewMatrix * pos;
            tint = vaColor + vec4(n + uv.xyz, 1.0) + vec4(vaUV1, light)
                + modelViewMatrixInverse * projectionMatrixInverse * gl_Position;
        }
        """;
    private static final String FRAGMENT = """
        #version 430
        in vec4 tint;
        uniform mat4 projectionMatrixInverse;
        uniform float alphaTestRef;
        out vec4 outColor3, outColor0;
        void main() {
            if (tint.a < alphaTestRef) discard;
            outColor3 = projectionMatrixInverse * tint;
            outColor0 = tint;
        }
        """;
    private static int previous;

    @BeforeAll
    static void setVersion() {
        previous = TransformTestSupport.pinGlslVersion(460);
    }

    @AfterAll
    static void restoreVersion() {
        TransformTestSupport.restoreGlslVersion(previous);
    }

    @ParameterizedTest
    @EnumSource(Instancing.class)
    void compilesVertexLayoutsIncludingIntegerEntityAttributes(Instancing instancing) {
        String vertex = VERTEX.replace("out vec4 tint;", "in ivec3 mc_Entity; out vec4 tint;")
            .replace("tint = vaColor", "tint = vec4(mc_Entity, 1) + vaColor");
        compile(TransformPatcher.patchAttributesInstanced(vertex, null, null, null, FRAGMENT,
            TransformTestSupport.TEX_LM, instancing));
    }

    @Test
    void compilesUntexturedAndUnlitDrawsAndFullScreenPasses() {
        compile(TransformPatcher.patchAttributes(VERTEX, null, FRAGMENT, new InputAvailability(false, false, false)));
        compile(TransformPatcher.patchComposite(VERTEX, null, FRAGMENT));
        compile(TransformPatcher.patchComposite("""
            #version 150
            out vec4 tint;
            void main() {
                gl_Position = projectionMatrix * vec4(vaPosition, 1.0);
                tint = vec4(vaUV0, 0.0, 1.0);
            }
            """, null, FRAGMENT));
    }

    @Test
    void compilesDhTerrainAndGenericVertexDecoders() {
        compile(TransformPatcher.patchDHTerrain("dh_terrain", VERTEX, null, null, null, FRAGMENT, Object2ObjectMaps.emptyMap()));
        compile(TransformPatcher.patchDHGeneric("dh_generic", VERTEX, null, null, null, FRAGMENT, Object2ObjectMaps.emptyMap()));
    }

    @ParameterizedTest
    @EnumSource(value = LineMode.class, names = {"PACK", "WIDE"})
    void compilesLegacyLineInputs(LineMode mode) {
        var source = new ProgramSource("gbuffers_line", VERTEX.replace("430 core", "430 compatibility"),
            null, null, null, FRAGMENT, null, null, null);
        compile(TransformPatcher.patchLine(source, TransformTestSupport.TEX_LM, false, mode));
    }

    @Test
    void keepsPerVertexArraysAndMapsMatricesAcrossTerrainStages() {
        String control = """
            #version 430 core
            layout(vertices=3) out;
            uniform mat4 modelViewMatrix;
            in vec4 tint[];
            out vec4 vaColor[];
            void main() {
                gl_out[gl_InvocationID].gl_Position = modelViewMatrix * gl_in[gl_InvocationID].gl_Position;
                vaColor[gl_InvocationID] = tint[gl_InvocationID];
            }
            """;
        String evaluation = """
            #version 430
            layout(triangles) in;
            uniform mat4 projectionMatrix;
            in vec4 vaColor[];
            out vec4 vaPosition;
            void main() {
                gl_Position = projectionMatrix * gl_in[0].gl_Position;
                vaPosition = vaColor[0];
            }
            """;
        String geometry = """
            #version 430 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            uniform vec3 chunkOffset;
            uniform mat3 normalMatrix;
            in vec4 vaPosition[];
            out vec4 tint;
            void main() {
                for (int i = 0; i < 3; ++i) {
                    tint = vaPosition[i] + vec4(normalMatrix * chunkOffset, 1.0);
                    gl_Position = gl_in[i].gl_Position;
                    EmitVertex();
                }
                EndPrimitive();
            }
            """;
        var source = new ProgramSource("gbuffers_terrain", VERTEX, geometry, control, evaluation, FRAGMENT, null, null, null);
        compile(TransformPatcher.patchCeleritasTerrain(source, true));
    }

    private static void compile(Map<PatchShaderType, String> stages) {
        stages.forEach((stage, source) -> {
            int kind = switch (stage) {
                case VERTEX -> Shaderc.shaderc_vertex_shader;
                case TESS_CONTROL -> Shaderc.shaderc_tess_control_shader;
                case TESS_EVAL -> Shaderc.shaderc_tess_evaluation_shader;
                case GEOMETRY -> Shaderc.shaderc_geometry_shader;
                case FRAGMENT -> Shaderc.shaderc_fragment_shader;
                default -> throw new IllegalArgumentException(stage.name());
            };
            var result = SpirvCompiler.compile(source, kind, "core-profile", SpirvCompiler.Options.vulkanForced460Core(), false);
            assertNotNull(result.spirv(), () -> stage + ": " + result.error() + "\n" + source);
            memFree(result.spirv());
        });
    }
}
