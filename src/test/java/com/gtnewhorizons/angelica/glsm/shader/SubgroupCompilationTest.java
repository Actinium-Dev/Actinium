package com.gtnewhorizons.angelica.glsm.shader;

import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class SubgroupCompilationTest {
    @Test
    void quadSwapCompilesWithAConstantMatrixTranspose() {
        String source = """
            #version 430 core
            #extension GL_KHR_shader_subgroup_quad : require
            layout(local_size_x = 64) in;
            layout(std430, binding = 0) buffer Output { float values[]; };
            const mat2 basis = mat2(1, 2, 3, 4);
            const mat2 transposed = transpose(basis);
            void main() {
                uint index = gl_GlobalInvocationID.x;
                values[index] = subgroupQuadSwapHorizontal(float(index)) * transposed[0][1];
            }
            """;
        var result = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "subgroup-quad",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        memFree(result.spirv());
    }
}
