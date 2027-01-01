package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.util.shaderc.Shaderc;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class WorkgroupInitializerTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyInitializersInWorkgroupStorageNeedTheDeviceFeature(boolean initializeShared) {
        String source = """
            #version 460 core
            #extension GL_EXT_null_initializer : require
            layout(local_size_x = 4) in;
            shared vec4 values[4]%s;
            vec4 global = {};
            layout(std430, binding=0) buffer Output { vec4 result; };
            void main() {
                vec4 local = {};
                uint i = gl_LocalInvocationIndex;
                values[i] = global + local + vec4(i);
                barrier();
                if (i == 0) result = values[3];
            }
            """.formatted(initializeShared ? " = {}" : "");
        var compiled = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "workgroup.comp",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(compiled.spirv(), compiled::error);
        try {
            assertEquals(initializeShared, ShaderManager.requiresWorkgroupInitialization(compiled.spirv()));
        } finally {
            memFree(compiled.spirv());
        }
    }
}
