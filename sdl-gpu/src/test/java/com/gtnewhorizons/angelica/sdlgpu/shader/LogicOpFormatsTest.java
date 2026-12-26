package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;

class LogicOpFormatsTest {
    @Test
    void sparseDestinationsFollowTheProgramSamplerInLocationOrder() {
        long key = LogicOpKey.mesaOp(GL11.GL_XOR);
        key = LogicOpKey.withClass(key, 2, LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_R16_UNORM));
        key = LogicOpKey.withClass(key, 0, LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM));
        var options = SpirvCompiler.Options.vulkanForced460Core();
        String source = SpirvCompiler.preprocess("""
            #version 460 core
            uniform sampler2D tex;
            in vec2 uv;
            const int first = 1;
            layout(location=first+1) out float red;
            layout(location=0) out vec4 color;
            void main() { color = texture(tex, uv); red = 0.25; }
            """, Shaderc.shaderc_fragment_shader, "logicop.frag", options);
        assertNotNull(source);
        String lowered = LogicOpLowering.lower(source, key, 7);
        var result = SpirvCompiler.compile(lowered, Shaderc.shaderc_fragment_shader, "logicop.frag", options, false);
        assertNotNull(result.spirv(), result::error);
        try {
            ShaderManager.remapSpirvForSDLGPU(result.spirv(), GL20.GL_FRAGMENT_SHADER);
            var reflection = ShaderManager.reflectStage(result.spirv(), false);
            assertEquals(List.of("tex", "angelica_LogicOpDst0", "angelica_LogicOpDst2"), reflection.samplerNames());
        } finally {
            memFree(result.spirv());
        }
    }
}
