package com.gtnewhorizons.angelica.sdlgpu.shader.msl;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.regex.Pattern;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memUTF8;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MslSampleOptionsTest {
    @Test
    void biasedShadowLookupRequiresMsl23EvenAfterTheShaderIsCached() {
        var compiled = SpirvCompiler.compile("""
            #version 460 core
            layout(set = 2, binding = 0) uniform sampler2DShadow tex;
            layout(location = 0) in vec3 uv;
            layout(location = 0) out vec4 color;
            void main() { color = vec4(texture(tex, uv, 3.0)); }
            """, Shaderc.shaderc_fragment_shader, "shadow-bias.frag", SpirvCompiler.Options.vulkanForced460Core(), false);
        var spirv = compiled.spirv();
        assertNotNull(spirv, compiled::error);
        int previous = BackendOptions.metalVersion();
        try {
            ShaderManager.remapSpirvForSDLGPU(spirv, GL20.GL_FRAGMENT_SHADER);
            latchMetalVersion(23);
            var metal = MslCrossCompile.compile(spirv, GL20.GL_FRAGMENT_SHADER, false).code();
            try {
                assertTrue(Pattern.compile("\\.sample_compare\\([^;]*\\bbias\\(").matcher(memUTF8(metal)).find());
            } finally {
                memFree(metal);
            }
            latchMetalVersion(22);
            assertThrows(RuntimeException.class, () -> memFree(MslCrossCompile.compile(spirv, GL20.GL_FRAGMENT_SHADER, false).code()));
        } finally {
            latchMetalVersion(previous);
            memFree(spirv);
        }
    }

    private static void latchMetalVersion(int version) {
        BackendOptions.latch(BackendOptions.configSdlGpu(), BackendOptions.configDriver(), BackendOptions.configMacVulkanDriver(),
            BackendOptions.configGlVersion(), BackendOptions.precisePosition(), version);
    }

    @Test
    void shaderFunctionsAndMetalSampleOptionsHaveDistinctNames() {
        var compiled = SpirvCompiler.compile("""
            #version 460 core
            layout(set = 2, binding = 0) uniform sampler2D tex;
            layout(location = 0) in vec2 uv;
            layout(location = 0) out vec4 color;
            float bias() { return uv.x * 0.5; }
            float level(float x) { return x * uv.y; }
            void main() {
                color = texture(tex, uv, bias()) + textureLod(tex, uv, level(2.0));
            }
            """, Shaderc.shaderc_fragment_shader, "sample-options.frag", SpirvCompiler.Options.vulkanForced460Core(), false);
        var spirv = compiled.spirv();
        assertNotNull(spirv, compiled::error);
        try {
            ShaderManager.remapSpirvForSDLGPU(spirv, GL20.GL_FRAGMENT_SHADER);
            var output = MslCrossCompile.compile(spirv, GL20.GL_FRAGMENT_SHADER, false);
            try {
                String metal = memUTF8(output.code());
                for (String option : new String[] { "bias", "level" }) {
                    assertTrue(Pattern.compile("\\.sample\\([^;]*\\b" + option + "\\(").matcher(metal).find(), metal);
                    assertFalse(Pattern.compile("\\bfloat\\s+" + option + "\\s*\\(").matcher(metal).find(), metal);
                }
            } finally {
                memFree(output.code());
            }
        } finally {
            memFree(spirv);
        }
    }
}
