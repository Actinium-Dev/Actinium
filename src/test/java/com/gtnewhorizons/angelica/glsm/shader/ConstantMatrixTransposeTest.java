package com.gtnewhorizons.angelica.glsm.shader;

import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class ConstantMatrixTransposeTest {
    @Test
    void rectangularTransposeKeepsColumnOrderInConstantExpressions() {
        String source = """
            #version 460 core
            layout(local_size_x = 1) in;
            const mat2x3 source = mat2x3(1, 2, 3, 4, 5, 6);
            #define TRANSPOSE(m) transpose(m)
            const mat3x2 result = TRANSPOSE(source);
            const bool correct = result[0] == vec2(1, 4) && result[1] == vec2(2, 5) && result[2] == vec2(3, 6);
            layout(std430, binding = 0) buffer Output { float values[correct ? 1 : -1]; };
            void main() { values[0] = result[1][0]; }
            """;
        assertCompiles(source);
    }

    @Test
    void constantTransposeAndReservedFunctionNameCompileTogether() {
        assertCompiles("""
            #version 460 core
            layout(local_size_x = 1) in;
            const mat2 source = mat2(1.0);
            const mat2 result = transpose(source);
            float gl_packHelper(float value) { return value; }
            layout(std430, binding = 0) buffer Output { float value; };
            void main() { value = gl_packHelper(result[0][0]); }
            """);
    }

    private static void assertCompiles(String source) {
        var compiled = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "constant-transpose",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(compiled.spirv(), compiled::error);
        memFree(compiled.spirv());
    }
}
