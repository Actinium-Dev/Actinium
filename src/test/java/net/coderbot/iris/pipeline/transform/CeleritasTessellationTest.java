package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.shaderpack.ProgramSource;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CeleritasTessellationTest {
    private static final String VERTEX = """
        #version 400 compatibility
        void main() {
            gl_Position = gl_Vertex;
            gl_FrontColor = gl_Color;
        }
        """;
    private static final String CONTROL = """
        #version 400 compatibility
        layout(vertices = 3) out;
        patch out float gain;
        void main() {
            gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
            if (gl_InvocationID == 0) {
                gain = 0.75;
                gl_TessLevelInner[0] = 1.0;
                gl_TessLevelOuter[0] = 1.0;
                gl_TessLevelOuter[1] = 1.0;
                gl_TessLevelOuter[2] = 1.0;
            }
        }
        """;
    private static final String EVALUATION = """
        #version 400 compatibility
        layout(triangles, equal_spacing, ccw) in;
        patch in float gain;
        out float evaluatedGain;
        void main() {
            evaluatedGain = gain;
            gl_Position = gl_ProjectionMatrix * (gl_in[0].gl_Position * gl_TessCoord.x
                + gl_in[1].gl_Position * gl_TessCoord.y + gl_in[2].gl_Position * gl_TessCoord.z);
        }
        """;
    private static final String GEOMETRY = """
        #version 400 compatibility
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 3) out;
        in float evaluatedGain[];
        out float gain;
        void main() {
            for (int i = 0; i < 3; i++) {
                gain = evaluatedGain[i];
                gl_Position = gl_in[i].gl_Position;
                EmitVertex();
            }
            EndPrimitive();
        }
        """;
    private static final String FRAGMENT = """
        #version 400 compatibility
        in float gain;
        layout(location = 0) out vec4 result;
        void main() { result = gl_Color * gain; }
        """;

    @Test
    void compilesAllStagesAndSeparatesControlAndEvaluationVariants() {
        int previous = TransformTestSupport.pinGlslVersion(460);
        try {
            var terrain = TransformPatcher.patchCeleritasTerrain(source(CONTROL, EVALUATION), true);
            compile(terrain.get(PatchShaderType.VERTEX), Shaderc.shaderc_vertex_shader);
            compile(terrain.get(PatchShaderType.TESS_CONTROL), Shaderc.shaderc_tess_control_shader);
            compile(terrain.get(PatchShaderType.TESS_EVAL), Shaderc.shaderc_tess_evaluation_shader);
            compile(terrain.get(PatchShaderType.GEOMETRY), Shaderc.shaderc_geometry_shader);
            compile(terrain.get(PatchShaderType.FRAGMENT), Shaderc.shaderc_fragment_shader);

            assertSame(terrain, TransformPatcher.patchCeleritasTerrain(source(CONTROL, EVALUATION), true));
            assertNotSame(terrain, TransformPatcher.patchCeleritasTerrain(source(CONTROL.replace("0.75", "0.5"), EVALUATION), true));
            assertNotSame(terrain, TransformPatcher.patchCeleritasTerrain(source(CONTROL, EVALUATION.replace("ccw", "cw")), true));
        } finally {
            TransformTestSupport.restoreGlslVersion(previous);
        }
    }

    @Test
    void controlWithoutEvaluationIdentifiesTheBrokenStage() {
        ShaderCompileException failure = assertThrows(ShaderCompileException.class,
            () -> TransformPatcher.patchCeleritasTerrain(source(CONTROL, null), false));
        assertEquals("gbuffers_terrain_cutout.tcs", failure.getFile());
    }

    private static ProgramSource source(String control, String evaluation) {
        return new ProgramSource("gbuffers_terrain_cutout", VERTEX, GEOMETRY, control, evaluation, FRAGMENT, null, null, null);
    }

    private static void compile(String source, int stage) {
        var result = SpirvCompiler.compile(source, stage, "terrain", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        memFree(result.spirv());
    }
}
