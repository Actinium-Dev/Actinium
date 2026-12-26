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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;

class LogicOpLoweringTest {
    @Test
    void namedConstantsSelectTheDestinationSamplersForAnOutputArray() {
        String source = """
            #version 460 core
            const int first = 1;
            const int count = first + 1;
            layout(location = first + 1, index = first - 1) out vec4 colors[count];
            void main() {
                colors[0] = vec4(1.0);
                colors[1] = vec4(0.5);
            }
            """;
        int format = LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM);
        long key = LogicOpFormats.mesaOp(GL11.GL_XOR);
        for (int location = 1; location <= 4; location++) key = LogicOpFormats.withClass(key, location, format);
        String lowered = LogicOpLowering.lower(source, key, 7);
        var result = SpirvCompiler.compile(lowered, Shaderc.shaderc_fragment_shader, "logic.frag",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        try {
            ShaderManager.remapSpirvForSDLGPU(result.spirv(), GL20.GL_FRAGMENT_SHADER);
            assertEquals(List.of("angelica_LogicOpDst2", "angelica_LogicOpDst3"),
                ShaderManager.reflectStage(result.spirv(), false).samplerNames());
        } finally {
            memFree(result.spirv());
        }
    }

    @Test
    void runtimeOutputLocationCannotChooseALogicOpDestination() {
        String source = """
            #version 460 core
            uniform int slot;
            layout(location = slot + 1) out vec4 color;
            void main() { color = vec4(1.0); }
            """;
        assertThrows(IllegalStateException.class, () -> LogicOpLowering.lower(source, LogicOpFormats.mesaOp(GL11.GL_XOR), 7));
    }
}
