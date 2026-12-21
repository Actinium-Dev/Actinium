package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class DHTerrainTransformerTest {
    @Test
    void compilesDhTextureAccessAcrossTerrainStagesAndGenericObjects() {
        int previous = TransformTestSupport.pinGlslVersion(460);
        try {
            String vertex = """
                #version 400
                void main() { gl_Position = gl_Vertex + vec4(gl_Normal, 0.0); }
                """;
            String control = """
                #version 400
                layout(vertices = 3) out;
                void main() { gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position; }
                """;
            String evaluation = """
                #version 400
                layout(triangles) in;
                void main() { gl_Position = gl_in[0].gl_Position; }
                """;
            String geometry = """
                #version 400
                layout(triangles) in;
                layout(triangle_strip, max_vertices = 3) out;
                float unusedGeometryHelper() { return 1.0; }
                void main() {
                    for (int i = 0; i < 3; i++) {
                        gl_Position = gl_in[i].gl_Position;
                        EmitVertex();
                    }
                }
                """;
            String fragment = """
                #version 400
                out vec4 color;
                float unusedFragmentHelper() { return 1.0; }
                void main() { color = dh_hasTexture() ? dh_sampleTexture() : vec4(1.0); }
                """;
            var terrain = TransformPatcher.patchDHTerrain("dh_terrain", vertex, control, evaluation, geometry,
                fragment, Object2ObjectMaps.emptyMap());
            compile(terrain.get(PatchShaderType.VERTEX), Shaderc.shaderc_vertex_shader);
            compile(terrain.get(PatchShaderType.TESS_CONTROL), Shaderc.shaderc_tess_control_shader);
            compile(terrain.get(PatchShaderType.TESS_EVAL), Shaderc.shaderc_tess_evaluation_shader);
            compile(terrain.get(PatchShaderType.GEOMETRY), Shaderc.shaderc_geometry_shader);
            compile(terrain.get(PatchShaderType.FRAGMENT), Shaderc.shaderc_fragment_shader);
            var generic = TransformPatcher.patchDHGeneric("dh_generic", vertex, null, null, null,
                fragment, Object2ObjectMaps.emptyMap());
            compile(generic.get(PatchShaderType.FRAGMENT), Shaderc.shaderc_fragment_shader);
        } finally {
            TransformTestSupport.restoreGlslVersion(previous);
        }
    }

    private static void compile(String source, int stage) {
        var result = SpirvCompiler.compile(source, stage, "dh-texture", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        memFree(result.spirv());
    }
}
