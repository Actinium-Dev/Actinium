package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.shaderc.SPV;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class StorageImageFormatsTest {
    @Test
    void nestedWritesUseEachArgumentsConcreteFormat() {
        validate("""
            layout(set=1, binding=0, r32f) writeonly uniform image2D scalar;
            layout(set=1, binding=1, rgba32f) writeonly uniform image2D vector;
            void save(writeonly image2D dst, vec4 value) { imageStore(dst, ivec2(0), value); }
            void publish(writeonly image2D a, writeonly image2D b) {
                save(a, vec4(9));
                save(b, vec4(1, 2, 3, 4));
            }
            void main() { publish(scalar, vector); }
            """, GL30.GL_R32F, GL30.GL_RGBA32F);
    }

    @Test
    void imageArgumentFromAnArrayUsesTheConcreteElementType() {
        validate("""
            layout(set=1, binding=0, r32f) writeonly uniform image2D targets[2];
            void save(writeonly image2D dst) { imageStore(dst, ivec2(0), vec4(1)); }
            void main() { save(targets[1]); }
            """, GL30.GL_R32F);
    }

    @Test
    void writesThroughAnImageParameterSurviveIntegerSamplerSplitting() {
        validate("""
            layout(set=0, binding=0) uniform usampler2D inputTex;
            layout(set=1, binding=0, r32ui) writeonly uniform uimage2D dst;
            void save(writeonly uimage2D target, uvec4 value) {
                if (value.x == 0u) return;
                imageStore(target, ivec2(0), value);
            }
            void main() { save(dst, texelFetch(inputTex, ivec2(0), 0)); }
            """, GL30.GL_R32UI);
    }

    private static void validate(String body, int... formats) {
        var result = SpirvCompiler.compile("#version 460 core\nlayout(local_size_x=1) in;\n" + body,
            Shaderc.shaderc_compute_shader, "image-parameters.comp", SpirvCompiler.Options.vulkanForced460Core(), false);
        var module = result.spirv();
        assertNotNull(module, result::error);
        long context = SPV.spvContextCreate(IntegerSampledImages.optimizerEnvironment(module.asIntBuffer()));
        var images = module;
        ByteBuffer split = null;
        try {
            int samplers = IntegerSampledImages.bindings(module);
            images = StorageImageFormats.lower(module, formats);
            split = IntegerSampledImages.split(images, samplers, 0, Integer.bitCount(samplers));
            assertEquals(SPV.SPV_SUCCESS, SPV.spvValidateBinary(context, split.asIntBuffer(), null));
        } finally {
            SPV.spvContextDestroy(context);
            if (split != null && split != images) memFree(split);
            if (images != module) memFree(images);
            memFree(module);
        }
    }
}
