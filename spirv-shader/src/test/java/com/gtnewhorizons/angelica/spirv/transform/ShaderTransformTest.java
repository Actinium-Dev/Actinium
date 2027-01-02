package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.spvc.Spv;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizons.angelica.spirv.util.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderTransformTest {
    private static final String HEADER = "#version 460 core\n";

    @Test
    void nestedSelectionsAccountForArgumentsDuplicatedByTheirCaller() {
        String source = HEADER + """
            uniform sampler2D tex[2][12];
            uniform int a, b, c;
            out vec4 color;
            vec4 blend(sampler2D x, sampler2D y, sampler2D z, vec4 value) {
                return value + texelFetch(x, ivec2(0), 0) + texelFetch(y, ivec2(0), 0) + texelFetch(z, ivec2(0), 0);
            }
            void main() {
                color = blend(tex[0][a], tex[0][b], tex[0][c],
                    blend(tex[1][a], tex[1][b], tex[1][c], vec4(0)));
            }
            """;
        var options = new TransformOptions(true, true, true, 16, 8, true, SpirvCompiler.Options.vulkanForced460Core());
        var result = OpaqueArrays.compile(source, ShaderTransform.shaderKindFor(GL20.GL_FRAGMENT_SHADER), "nested_args", options, false);
        assertNull(result.spirv());
        assertNotNull(result.error());
        assertTrue(result.error().contains("blend") && result.error().contains("nested") && result.error().contains("SPIR-V"), result.error());
    }

    @ParameterizedTest
    @CsvSource({"16, 6", "16, 20"})
    void ambiguousSamplerCallsReportTheRequiredDescriptorCombinations(int length, int parameters) {
        String formals = IntStream.range(0, parameters).mapToObj(i -> "sampler2D p" + i).collect(Collectors.joining(", "));
        String arguments = IntStream.range(0, parameters).mapToObj(i -> "tex[indices[" + i + "]]").collect(Collectors.joining(", "));
        String source = HEADER + """
            uniform sampler2D tex[%d];
            uniform int indices[%d];
            out vec4 color;
            vec4 shade(float x) { return vec4(x); }
            vec4 shade(%s) { return texelFetch(p0, ivec2(0), 0); }
            void main() { color = shade(%s); }
            """.formatted(length, parameters, formals, arguments);
        var options = new TransformOptions(true, true, true, length, 8, true, SpirvCompiler.Options.vulkanForced460Core());
        var result = OpaqueArrays.compile(source, ShaderTransform.shaderKindFor(GL20.GL_FRAGMENT_SHADER), "many_args", options, false);
        assertNull(result.spirv());
        assertNotNull(result.error());
        String required = BigInteger.valueOf(length).pow(parameters).toString();
        assertTrue(result.error().contains("shade") && result.error().contains(required) && result.error().contains("SPIR-V"), result.error());
    }

    @Test
    void nestedImageHelpersPreserveScalarOverloadsAndForwardDeclarations() {
        final String body = """
            #extension GL_EXT_shader_image_load_formatted : require
            layout(local_size_x = 1) in;
            layout(binding = 0) readonly uniform uimage2D src[1];
            layout(binding = 1) readonly uniform uimage2D mask;
            layout(binding = 2, r32ui) writeonly uniform uimage2D result;
            uvec4 fetchValue(ivec2, readonly uimage2D);
            uvec4 fetchValue(ivec2 pixel, uint mask) { return uvec4(mask); }
            uvec4 sampleAt(readonly uimage2D imageArg) {
                return fetchValue(imageSize(imageArg) - 1, imageArg);
            }
            uvec4 fetchValue(ivec2 pixel, readonly uimage2D mask) {
                return imageLoad((mask), pixel) + fetchValue(pixel, 1u);
            }
            void main() {
                imageStore(result, ivec2(0), sampleAt((src)[0]) + sampleAt(mask));
            }
            """;
        final TransformOptions options = new TransformOptions(true, true, true, 4, 4, true, SpirvCompiler.Options.vulkanForced460Core());
        final StageReflection stage = assertEquivalent(options, body, GL43.GL_COMPUTE_SHADER, null, null);
        assertEquals(Set.of("src", "mask", "result"), Set.copyOf(stage.storageImageNames()));
        assertEquals(2, stage.numReadonlyStorageTextures());
        assertEquals(1, stage.numReadwriteStorageTextures());
    }

    @Test
    void partialImageArrayArgumentsPreserveBothDimensionsAndForwardDeclarations() {
        final String body = """
            #extension GL_EXT_shader_image_load_formatted : require
            layout(local_size_x = 1) in;
            const int n = 2;
            layout(binding = 0) readonly uniform image2D[n] pixels[2];
            layout(binding = 4, r32f) writeonly uniform image2D result;
            vec4 readValue(readonly image2D[2], int);
            vec4 sampleAt(readonly image2D[n] src[2], int x) {
                return readValue(src[1], x) + readValue(src[0], x);
            }
            vec4 readValue(readonly image2D img[n], int x) {
                return imageLoad(img[x], ivec2(x, 0));
            }
            void main() {
                int x = int(gl_WorkGroupID.x);
                imageStore(result, ivec2(x, 0), sampleAt((pixels), x));
            }
            """;
        final TransformOptions options = new TransformOptions(true, true, true, 8, 8, true, SpirvCompiler.Options.vulkanForced460Core());
        final StageReflection stage = assertEquivalent(options, body, GL43.GL_COMPUTE_SHADER, null, null);
        assertEquals(Set.of("pixels[0][0]", "pixels[0][1]", "pixels[1][0]", "pixels[1][1]", "result"),
            Set.copyOf(stage.storageImageNames()));
    }

    @Test
    void arrayParameterAccessOnlyBindsTheDeclaredUniform() {
        final String body = """
            #extension GL_EXT_shader_image_load_formatted : require
            layout(local_size_x = 1) in;
            const int n = 1;
            layout(binding = 0) readonly uniform iimage2D[n] pixels;
            layout(binding = 2, rgba32i) writeonly uniform iimage2D result;
            ivec4 sampleAt(readonly iimage2D[1]);
            void main() { imageStore(result, ivec2(0), sampleAt(pixels)); }
            ivec4 sampleAt(readonly iimage2D img[n]) {
                return imageLoad(img[0], imageSize(img[0]) - 1);
            }
            """;
        final TransformOptions options = new TransformOptions(true, true, true, 4, 4, true, SpirvCompiler.Options.vulkanForced460Core());
        final StageReflection stage = assertEquivalent(options, body, GL43.GL_COMPUTE_SHADER, null, null);
        assertEquals(Set.of("pixels", "result"), Set.copyOf(stage.storageImageNames()));
        assertEquals(1, stage.numReadonlyStorageTextures());
    }

    @ParameterizedTest
    @CsvSource({"true, ID, true", "false, ID, false", "true, Index, false"})
    void onlyGlInstanceIdRequiresDrawParametersOnVulkan(boolean relativeId, String suffix, boolean requiresDrawParameters) {
        final TransformOptions options = new TransformOptions(true, true, true, 1, 1, true, SpirvCompiler.Options.vulkanForced460Core());
        final String header = HEADER + "#define INSTANCE(suffix) gl_Instance ## suffix\n";
        final String macro = "void main() { gl_Position = vec4(float(INSTANCE(" + suffix + "))); }";
        final String body = "void main() { gl_Position = vec4(float(gl_Instance" + suffix + ")); }";
        final int type = GL20.GL_VERTEX_SHADER;
        final var full = ShaderTransform.applyPrewarmTransformsFull(options, header + macro, null, 0, type, null, null, relativeId);
        final var handoff = ShaderTransform.applyPrewarmTransformsFull(options, HEADER + body,
            GlslTransformUtils.parseFullQuiet(body), HEADER.length(), type, null, null, relativeId);
        final int kind = ShaderTransform.shaderKindFor(type);
        final ByteBuffer expected = compileOrFail(full.source(), kind);
        try {
            final ByteBuffer actual = compileOrFail(handoff.source(), kind);
            try {
                assertEquals(expected, actual);
                final var words = actual.asIntBuffer();
                boolean drawParameters = false;
                for (int i = 5; i < words.limit(); i += words.get(i) >>> 16) {
                    if ((words.get(i) & 0xffff) == Spv.SpvOpCapability && words.get(i + 1) == Spv.SpvCapabilityDrawParameters) {
                        drawParameters = true;
                    }
                }
                assertEquals(requiresDrawParameters, drawParameters);
            } finally {
                memFree(actual);
            }
        } finally {
            memFree(expected);
        }
    }

    @Test
    void relativeInstanceIdSharesTheArbBaseInstanceInput() {
        var options = new TransformOptions(true, true, true, 1, 1, true, SpirvCompiler.Options.vulkanForced460Core());
        String source = """
            #version 430 core
            #extension GL_ARB_shader_draw_parameters : require
            void main() { gl_Position = vec4(float(gl_InstanceID), float(gl_BaseInstanceARB), 0, 1); }
            """;
        var result = ShaderTransform.applyPrewarmTransformsFull(options, source, null, 0, GL20.GL_VERTEX_SHADER, null, null, true);
        var binary = compileOrFail(result.source(), ShaderTransform.shaderKindFor(GL20.GL_VERTEX_SHADER));
        try {
            var words = binary.asIntBuffer();
            int inputs = 0;
            for (int i = 5; i < words.limit(); i += words.get(i) >>> 16) {
                if ((words.get(i) & 0xffff) == Spv.SpvOpDecorate && words.get(i + 2) == Spv.SpvDecorationBuiltIn
                    && words.get(i + 3) == Spv.SpvBuiltInBaseInstance) inputs++;
            }
            assertEquals(1, inputs);
        } finally {
            memFree(binary);
        }
    }

    @Test
    void treeHandoffPreservesVertexMetadataAndBothUniformBlocks() {
        final String body = """
            layout(location = 5) in vec3 position;
            in vec3 offset;
            uniform bool enabled;
            uniform float frameTime;
            uniform mat4 projection;
            void main() {
                gl_Position = projection * vec4(position + (enabled ? offset * frameTime : vec3(0)), 1.0);
            }
            """;
        final var frame = new PerFrameUniformBlock(List.of(new Member("frameTime", UniformType.FLOAT)));
        final var pass = new PerFrameUniformBlock(List.of(new Member("projection", UniformType.MAT4)));
        final TransformOptions options = new TransformOptions(true, true, true, 1, 1, true, SpirvCompiler.Options.vulkanForced460Core());
        final StageReflection stage = assertEquivalent(options, body, GL20.GL_VERTEX_SHADER, frame, pass);
        assertEquals(List.of("position"), stage.inputs().stream().filter(StageVariable::explicit).map(StageVariable::name).toList());
        final var frameBlock = stage.blocks()[PerFrameBlockInjector.BLOCK_PER_FRAME];
        final var passBlock = stage.blocks()[PerFrameBlockInjector.BLOCK_PER_PASS];
        assertTrue(frameBlock.readOnly());
        assertTrue(passBlock.readOnly());
        assertEquals("frameTime", frameBlock.members().get(0).name());
        assertEquals("projection", passBlock.members().get(0).name());
    }

    @Test
    void tessellationStagesCompileWithTheirOwnShaderKind() {
        final String control = HEADER + """
            layout(vertices = 3) out;
            void main() { gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position; }
            """;
        final String evaluation = HEADER + """
            layout(triangles) in;
            void main() { gl_Position = gl_in[0].gl_Position; }
            """;
        memFree(compileOrFail(control, ShaderTransform.shaderKindFor(GL40.GL_TESS_CONTROL_SHADER)));
        memFree(compileOrFail(evaluation, ShaderTransform.shaderKindFor(GL40.GL_TESS_EVALUATION_SHADER)));
    }

    @ParameterizedTest
    @CsvSource({"1, 1, false", "1, 2, true", "2, 2, false"})
    void computeReservesReadOnlySlotsForIntegerSamplers(int samplerSlots, int textureSlots, boolean moveFloatSampler) {
        final String body = """
            layout(local_size_x = 1) in;
            layout(rgba32f, binding = 0) uniform writeonly image2D outputImage;
            uniform sampler2D dataTexture;
            uniform isampler2D flags;
            uniform sampler2D unused;
            void main() {
                vec4 value = texelFetch(dataTexture, ivec2(0), 0) + vec4(texelFetch(flags, ivec2(0), 0));
                imageStore(outputImage, ivec2(0), value);
            }
            """;
        final TransformOptions options = new TransformOptions(true, true, true, samplerSlots, textureSlots, true,
            SpirvCompiler.Options.vulkanForced460Core());
        final StageReflection stage = assertEquivalent(options, body, GL43.GL_COMPUTE_SHADER, null, null);
        assertEquals(moveFloatSampler ? Set.of("flags") : Set.of("flags", "dataTexture"), Set.copyOf(stage.samplerNames()));
        final List<String> moved = stage.storageImageNames().stream().filter(SamplerOverflow::isMoved)
            .map(SamplerOverflow::originalName).toList();
        assertEquals(moveFloatSampler ? List.of("dataTexture") : List.of(), moved);
    }

    private static ByteBuffer compileTransformed(Transformed source, int kind, TransformOptions options) {
        final var result = OpaqueArrays.compile(source.source(), kind, "test_shader", options, false);
        assertNotNull(result.spirv(), result::error);
        return result.spirv();
    }

    private static StageReflection assertEquivalent(TransformOptions options, String body, int type,
                                                    PerFrameUniformBlock frame, PerFrameUniformBlock pass) {
        final String source = HEADER + body;
        final Transformed full = ShaderTransform.applyPrewarmTransformsFull(options, source, type, frame, pass);
        final Transformed handoff = ShaderTransform.applyPrewarmTransformsFull(options, source,
            GlslTransformUtils.parseFullQuiet(body), HEADER.length(), type, frame, pass);
        assertEquals(full.boolUniforms(), handoff.boolUniforms());
        assertEquals(full.explicitVsInputs(), handoff.explicitVsInputs());
        final int kind = ShaderTransform.shaderKindFor(type);
        final ByteBuffer expected = compileTransformed(full, kind, options);
        try {
            final ByteBuffer actual = compileTransformed(handoff, kind, options);
            try {
                assertEquals(expected, actual);
                return SpirvReflector.reflect(actual, type == GL20.GL_VERTEX_SHADER, 0, handoff.explicitVsInputs());
            } finally {
                memFree(actual);
            }
        } finally {
            memFree(expected);
        }
    }
}
