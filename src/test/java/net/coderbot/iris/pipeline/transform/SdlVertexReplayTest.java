package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spvc;

import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SdlVertexReplayTest {
    @ParameterizedTest
    @ValueSource(strings = {"", "ARB"})
    void replayBindsDrawAndInstanceParametersUsedOnlyByImageWrites(String suffix) {
        String vertex = """
            #version 460 core
            #extension GL_ARB_shader_draw_parameters : require
            layout(location=1) in uint material;
            layout(rgba32f) writeonly uniform image2D result;
            void main() {
                gl_Position = vec4(0, 0, 0, 1);
                imageStore(result, ivec2(gl_DrawID%1$s, gl_InstanceID),
                    vec4(gl_BaseInstance%1$s, gl_BaseVertex%1$s, gl_VertexID, material));
            }
            """.formatted(suffix);
        var extracted = RwImageStoreExtractor.tryExtractVertexReplay(vertex);
        assertNotNull(extracted);
        SdlShaderTransformsTest.assertCompiles(extracted.strippedSource(), GL20.GL_VERTEX_SHADER);
        String compute = extracted.computeSource();
        assertEquals(List.of("result"), RwImageStoreExtractor.parseVertexReplayImages(compute));
        assertEquals(List.of(new RwImageStoreExtractor.VertexInput("material", "uint", 1)),
            RwImageStoreExtractor.parseVertexReplayInputs(compute));
        String transformed = ShaderManager.applyPrewarmTransformsFull(compute, GL43.GL_COMPUTE_SHADER, null, null).source();
        var compiled = SpirvCompiler.compile(transformed, Shaderc.shaderc_compute_shader, "draw-replay",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(compiled.spirv(), compiled::error);
        try {
            var bindings = ShaderManager.remapSpirvForComputeSDLGPU(compiled.spirv());
            assertEquals(1, bindings.rwStorageTextureGlSlots().length);
            var stage = SpirvReflector.reflectStage(compiled.spirv(), ShaderType.COMPUTE, 0);
            var parameters = stage.uboMembers().stream().filter(member -> member.name().equals("_vg_parameters")).findFirst().orElseThrow();
            assertEquals(Spvc.SPVC_BASETYPE_INT32, parameters.baseType());
            assertEquals(2, parameters.vectorSize());
        } finally {
            memFree(compiled.spirv());
        }
    }
}
