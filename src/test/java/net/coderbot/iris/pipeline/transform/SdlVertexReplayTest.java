package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spvc;

import java.util.List;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SdlVertexReplayTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "image2D result; layout(rgba32f) readonly uniform image2D src | (result) | (src)",
        "image2D result[1]; layout(rgba32f) readonly uniform image2D[1] src | result[0] | src[0]",
        "image2D[1] result; layout(rgba32f) readonly uniform image2D src[1] | ((result)[0]) | (src[0])",
        "image2D result[COUNT], src[COUNT] | (result[COUNT-1]) | (src)[COUNT-1]",
        "image2D[1] src, result | result[0] | src[0]",
        "image2D result[1], src | (result)[0] | (src)"
    })
    void replayBindsImageDeclarationsAndPreservesTheirAccessExpressions(String images, String write, String read) {
        String vertex = """
            #version 460 core
            const int COUNT = 2 - 1;
            layout(rgba32f) uniform %s;
            void main() {
                ivec2 pixel = imageSize(%s) - 1;
                gl_Position = vec4(pixel, 0, 1);
                imageStore(%s, ivec2(0), imageLoad(%s, pixel));
            }
            """.formatted(images, read, write, read);
        var extracted = RwImageStoreExtractor.tryExtractVertexReplay(vertex);
        assertNotNull(extracted);
        SdlShaderTransformsTest.assertCompiles(extracted.strippedSource(), GL20.GL_VERTEX_SHADER);
        String compute = extracted.computeSource();
        assertEquals(List.of("result"), RwImageStoreExtractor.parseVertexReplayImages(compute));
        assertEquals(List.of("src"), RwImageStoreExtractor.parseVertexReplayReadImages(compute));
        String transformed = ShaderManager.applyPrewarmTransformsFull(compute, GL43.GL_COMPUTE_SHADER, null, null).source();
        var compiled = SpirvCompiler.compile(transformed, Shaderc.shaderc_compute_shader, "image-replay",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(compiled.spirv(), compiled::error);
        try {
            var bindings = ShaderManager.remapSpirvForComputeSDLGPU(compiled.spirv());
            assertArrayEquals(new String[]{"result"}, bindings.rwStorageTextureNames());
            assertArrayEquals(new int[]{0}, bindings.rwStorageTextureGlSlots());
            assertArrayEquals(new String[]{"src"}, bindings.roStorageTextureNames());
            assertArrayEquals(new int[]{1}, bindings.roStorageTextureGlSlots());
        } finally {
            memFree(compiled.spirv());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"uimage2D counter[1]", "uimage2D[1] counter"})
    void replayTracksTheImageWhoseAtomicOperationRequiresDeviceSupport(String image) {
        String source = """
            #version 460 core
            layout(r32ui) uniform %s;
            void main() {
                uint previous = imageAtomicAdd(((counter)[0]), ivec2(0), 1u);
                gl_Position = vec4(previous);
            }
            """.formatted(image);
        var replay = RwImageStoreExtractor.tryExtractVertexReplay(source);
        assertNotNull(replay);
        assertEquals(Set.of("counter"), replay.atomicImages());
        SdlShaderTransformsTest.assertCompiles(replay.strippedSource(), GL20.GL_VERTEX_SHADER);
        SdlShaderTransformsTest.assertCompiles(replay.computeSource(), GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"image2D result[2]", "image2D[2] result"})
    void oneReplayBindingCannotRepresentMultipleImages(String declaration) {
        String source = """
            #version 460 core
            layout(rgba32f) writeonly uniform %s;
            void main() {
                imageStore(result[0], ivec2(0), vec4(1));
                imageStore(result[1], ivec2(0), vec4(2));
            }
            """.formatted(declaration);
        assertNull(RwImageStoreExtractor.tryExtractVertexReplay(source));
    }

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
