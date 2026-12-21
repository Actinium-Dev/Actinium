package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

/** Compiles the generated clear variants, including the depth-only template's empty entry point. */
class AttachmentClearShaderTest {
    @ParameterizedTest
    @ValueSource(ints = {1, 4, 8})
    void generatesValidColorOutputsFromAnEmptyMain(int outputs) {
        final String source = AttachmentClear.withColorOutputs("#version 460 core\nvoid main() {}", outputs);
        final String nativeSource = ShaderManager.applyPrewarmTransformsFull(source, GL20.GL_FRAGMENT_SHADER, null, null).source();
        final var compiled = SpirvCompiler.compile(nativeSource, Shaderc.shaderc_fragment_shader, "attachment-clear-empty.frag",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(compiled.spirv(), compiled::error);
        memFree(compiled.spirv());
    }
}
