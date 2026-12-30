package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ImageArgumentsTest {
    private static final String HEADER = """
        #version 460 core
        #extension GL_EXT_shader_image_load_formatted : require
        """;

    @Test
    void readsAnImageBeforeAStoreToTheSameBinding() {
        var replay = extract("""
            uniform image2D history;
            vec4 prior(readonly image2D a) { return imageLoad(a, ivec2(0)); }
            void main() {
                vec4 p = prior(history);
                imageStore(history, ivec2(1), p);
                gl_Position = p;
            }
            """);
        assertEquals(List.of(), RwImageStoreExtractor.parseVertexReplayReadImages(replay.computeSource()));
        assertEquals(1, instructions(replay.strippedSource(), GL20.GL_VERTEX_SHADER, Spv.SpvOpImageFetch));
        assertEquals(1, instructions(replay.computeSource(), GL43.GL_COMPUTE_SHADER, Spv.SpvOpImageRead));
    }

    @ParameterizedTest
    @ValueSource(strings = {"writeonly ", ""})
    void preservesTheAccessRequiredByTheStoreParameter(String qualifier) {
        extract("""
            uniform image2D history;
            void save(%simage2D a) { imageStore(a, ivec2(0), vec4(1)); }
            void main() { save(history); gl_Position = vec4(0); }
            """.formatted(qualifier));
    }

    @Test
    void forwardsAnArrayThroughAPrototypeAndPreservesSideEffects() {
        var replay = extract("""
            uniform image2D history[1], shadow;
            int save(inout int, writeonly image2D, int);
            int forward(writeonly image2D a[1], inout int i) {
                int index = 0;
                int result = save(i, (a)[index++], i + 1);
                return result + index;
            }
            int save(inout int i, writeonly image2D shadow, int j) {
                imageStore(shadow, ivec2(i++, 0), vec4(j));
                return i;
            }
            void main() { int i = 0; gl_Position = vec4(forward(history, i)); }
            """);
        assertEquals(List.of(), RwImageStoreExtractor.parseVertexReplayReadImages(replay.computeSource()));
        var raster = GlslTransformUtils.parseShader(replay.strippedSource()).full();
        var increments = GlslAstHelpers.collectAll(raster, GLSLParser.Postfix_expressionContext.class).stream()
            .filter(p -> p.INC_OP() != null).map(p -> p.postfix_expression().getText()).toList();
        assertEquals(List.of("index", "i"), increments);
    }

    @ParameterizedTest
    @ValueSource(strings = {"n", "1", "int(1.0)", "-n", "gl_VertexID + 1"})
    void distinguishesOverloadsWithTheSameImageType(String index) {
        var replay = extract("""
            uniform image2D history, source;
            vec4 sampleOrSave(readonly image2D tex, float x) { return imageLoad(tex, ivec2(x)); }
            vec4 sampleOrSave(writeonly image2D tex, int x) {
                imageStore(tex, ivec2(0), vec4(x));
                return vec4(x);
            }
            void main() {
                int n = 1;
                gl_Position = sampleOrSave(source, 0.0) + sampleOrSave(history, %s);
            }
            """.formatted(index));
        assertEquals(List.of("source"), RwImageStoreExtractor.parseVertexReplayReadImages(replay.computeSource()));
    }

    @Test
    void forwardsAnUnqualifiedReadParameterToTheComputeSampler() {
        var replay = extract("""
            uniform image2D history, source;
            vec4 prior(image2D a) { return imageLoad(a, ivec2(0)); }
            void main() {
                vec4 p = prior(source);
                imageStore(history, ivec2(1), p);
                gl_Position = p;
            }
            """);
        assertEquals(List.of("source"), RwImageStoreExtractor.parseVertexReplayReadImages(replay.computeSource()));
    }

    @Test
    void keepsTheIndexUpdateInsideANestedAtomicArgument() {
        var replay = RwImageStoreExtractor.tryExtractVertexReplay(HEADER + """
            layout(r32ui) uniform uimage2D history, aux;
            void main() {
                int idx = 0;
                imageStore(history, ivec2(0), uvec4(imageAtomicAdd(aux, ivec2(idx++, 0), 1u)));
                gl_Position = vec4(idx);
            }
            """);
        assertNotNull(replay);
        assertEquals(Set.of("history", "aux"), replay.writtenImages());
        assertEquals(Set.of("aux"), replay.atomicImages());
        assertEquals(1, instructions(replay.strippedSource(), GL20.GL_VERTEX_SHADER, Spv.SpvOpIAdd));
        assertEquals(1, instructions(replay.computeSource(), GL43.GL_COMPUTE_SHADER, Spv.SpvOpAtomicIAdd));
    }

    @Test
    void ignoresOverloadedBuiltinAndUncalledParameterShadowingTheGlobal() {
        assertNull(RwImageStoreExtractor.tryExtractVertexReplay(HEADER + """
            uniform image2D history;
            void save(writeonly image2D history) { imageStore(history, ivec2(0), vec4(1)); }
            vec4 imageStore(readonly image2D a, float x) { return imageLoad(a, ivec2(x)); }
            void main() { gl_Position = imageStore(history, 0.0); }
            """));
    }

    private static RwImageStoreExtractor.Result extract(String shader) {
        var replay = RwImageStoreExtractor.tryExtractVertexReplay(HEADER + shader);
        assertNotNull(replay);
        assertEquals(Set.of("history"), replay.writtenImages());
        assertEquals(0, instructions(replay.strippedSource(), GL20.GL_VERTEX_SHADER, Spv.SpvOpImageWrite));
        assertEquals(1, instructions(replay.computeSource(), GL43.GL_COMPUTE_SHADER, Spv.SpvOpImageWrite));
        return replay;
    }

    private static int instructions(String source, int stage, int opcode) {
        var transformed = ShaderManager.applyPrewarmTransformsFull(source, stage, null, null).source();
        int kind = stage == GL43.GL_COMPUTE_SHADER ? Shaderc.shaderc_compute_shader : Shaderc.shaderc_vertex_shader;
        var result = SpirvCompiler.compile(transformed, kind, "image-arguments", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), () -> result.error() + "\n" + transformed);
        try {
            var words = result.spirv().asIntBuffer();
            int count = 0;
            for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
                if (SpirvWords.opcode(words, i) == opcode) count++;
            }
            return count;
        } finally {
            memFree(result.spirv());
        }
    }
}
