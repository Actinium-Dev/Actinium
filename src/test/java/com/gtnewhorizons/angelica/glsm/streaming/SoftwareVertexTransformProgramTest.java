package com.gtnewhorizons.angelica.glsm.streaming;

import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoftwareVertexTransformProgramTest {
    private static final int SPIRV_MAGIC = 0x07230203;
    private static final int OP_ENTRY_POINT = 15;
    private static final int EXECUTION_MODEL_GL_COMPUTE = 5;

    @Test
    void expandedProductionSourceCompilesToAComputeModuleWithoutAGpuContext() {
        final long compiler = Shaderc.shaderc_compiler_initialize();
        assertNotEquals(0L, compiler);
        try {
            final long options = Shaderc.shaderc_compile_options_initialize();
            assertNotEquals(0L, options);
            try {
                Shaderc.shaderc_compile_options_set_source_language(options, Shaderc.shaderc_source_language_glsl);
                Shaderc.shaderc_compile_options_set_target_env(options,
                    Shaderc.shaderc_target_env_opengl, Shaderc.shaderc_env_version_opengl_4_5);
                Shaderc.shaderc_compile_options_set_auto_map_locations(options, true);
                final long result = Shaderc.shaderc_compile_into_spv(compiler, SoftwareVertexTransformProgram.source(),
                    Shaderc.shaderc_compute_shader, "software_vertices.comp", "main", options);
                assertNotEquals(0L, result);
                try {
                    assertEquals(Shaderc.shaderc_compilation_status_success,
                        Shaderc.shaderc_result_get_compilation_status(result),
                        () -> Shaderc.shaderc_result_get_error_message(result));
                    final ByteBuffer module = Shaderc.shaderc_result_get_bytes(result);
                    assertNotNull(module);
                    assertComputeModule(module.order(ByteOrder.LITTLE_ENDIAN));
                } finally {
                    Shaderc.shaderc_result_release(result);
                }
            } finally {
                Shaderc.shaderc_compile_options_release(options);
            }
        } finally {
            Shaderc.shaderc_compiler_release(compiler);
        }
    }

    private static void assertComputeModule(ByteBuffer module) {
        final int first = module.position();
        final int end = module.limit();
        assertTrue(module.remaining() >= 5 * Integer.BYTES);
        assertEquals(0, module.remaining() % Integer.BYTES);
        assertEquals(SPIRV_MAGIC, module.getInt(first));
        assertTrue(module.getInt(first + 3 * Integer.BYTES) > 0, "SPIR-V must declare an ID bound");
        boolean computeEntryPoint = false;
        for (int offset = first + 5 * Integer.BYTES; offset < end;) {
            final int instruction = module.getInt(offset);
            final int words = instruction >>> 16;
            assertTrue(words > 0 && (long) offset + (long) words * Integer.BYTES <= end,
                "SPIR-V instruction must fit the module");
            if ((instruction & 0xFFFF) == OP_ENTRY_POINT && words >= 4) {
                computeEntryPoint |= module.getInt(offset + Integer.BYTES) == EXECUTION_MODEL_GL_COMPUTE;
            }
            offset += words * Integer.BYTES;
        }
        assertTrue(computeEntryPoint, "SPIR-V must contain a compute entry point");
    }
}
