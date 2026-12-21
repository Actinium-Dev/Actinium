package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.SPV;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class IntegerSampledImagesTest {
    @Test
    void splitsMixedSamplersWhenASeparateTextureSharesTheImageType() {
        String fragment = """
            #version 460 core
            #extension GL_EXT_samplerless_texture_functions : require
            layout(set=2, binding=0) uniform sampler2D color;
            layout(set=2, binding=2) uniform texture2D history;
            layout(set=2, binding=1) uniform usampler2D indices;
            layout(location=0) out vec4 result;
            void main() {
                result = texture(color, vec2(0.5)) + texelFetch(history, ivec2(0), 0)
                    + vec4(texelFetch(indices, ivec2(0), 0));
            }
            """;
        var compiled = SpirvCompiler.compile(fragment, Shaderc.shaderc_fragment_shader, "mixed.frag",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        ByteBuffer module = compiled.spirv();
        assertNotNull(module, compiled::error);
        long context = SPV.spvContextCreate(SPV.SPV_ENV_VULKAN_1_0);
        ByteBuffer split = module;
        try {
            int mask = IntegerSampledImages.bindings(module);
            assertEquals(1 << 1, mask);
            split = IntegerSampledImages.split(module, mask, 2, 3);
            assertEquals(SPV.SPV_SUCCESS, SPV.spvValidateBinary(context, split.asIntBuffer(), null));
        } finally {
            SPV.spvContextDestroy(context);
            if (split != module) memFree(split);
            memFree(module);
        }
    }

    @Test
    void splitsIntegerSamplerFromSubgroupSpirv13ComputeModule() {
        String compute = """
            #version 430 core
            #extension GL_KHR_shader_subgroup_quad : require
            layout(local_size_x = 64) in;
            layout(set = 0, binding = 0) uniform usampler2D integerSampler;
            layout(std430, set = 0, binding = 1) buffer Output { float values[]; };
            const mat2 basis = mat2(1, 2, 3, 4);
            const mat2 transposed = transpose(basis);
            void main() {
                uint index = gl_GlobalInvocationID.x;
                values[index] = subgroupQuadSwapHorizontal(float(index)) * transposed[0][1];
            }
            """;
        var compiled = SpirvCompiler.compile(compute, Shaderc.shaderc_compute_shader, "subgroup-integer-sampler.comp",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        ByteBuffer module = compiled.spirv();
        assertNotNull(module, compiled::error);
        long context = SPV.spvContextCreate(SPV.SPV_ENV_VULKAN_1_1);
        ByteBuffer split = module;
        try {
            int mask = IntegerSampledImages.bindings(module);
            assertEquals(1, mask);
            split = IntegerSampledImages.split(module, mask, 0, 2);
            assertEquals(SPV.SPV_SUCCESS, SPV.spvValidateBinary(context, split.asIntBuffer(), null));
        } finally {
            SPV.spvContextDestroy(context);
            if (split != module) memFree(split);
            memFree(module);
        }
    }
}
