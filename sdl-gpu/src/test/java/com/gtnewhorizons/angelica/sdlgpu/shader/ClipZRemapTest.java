package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.sdlgpu.shader.msl.MslCrossCompile;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memUTF8;

class ClipZRemapTest {
    @ParameterizedTest
    @ValueSource(strings = {"temporary", "invariant", "precise", "helper"})
    void positionCalculationsPreventContractionWithoutRestrictingOtherOutputs(String shape) {
        final String qualifier = switch (shape) {
            case "invariant" -> "invariant gl_Position;";
            case "precise" -> "precise gl_Position;";
            default -> "";
        };
        final String source = """
            #version 460 core
            layout(std140) uniform Mats { mat4 proj; mat4 view; mat4 viewInv; mat4 mv; vec4 ab; };
            in vec3 positionIn;
            out float unrelated;
            """ + qualifier + (shape.equals("helper") ? """
            void place(vec4 p) { gl_Position = proj * (view * p); }
            void main() {
                unrelated = ab.x * ab.y;
                place(vec4(positionIn, 1.0));
            }
            """ : """
            void main() {
                vec4 position = viewInv * (mv * vec4(positionIn, 1.0));
                unrelated = ab.x * ab.y;
                gl_Position = proj * (view * position);
            }
            """);
        final String transformed = ShaderManager.applyPrewarmTransformsFull(source, GL20.GL_VERTEX_SHADER, null, null).source();
        final var result = SpirvCompiler.compile(transformed, Shaderc.shaderc_vertex_shader,
            "coplanar-position-" + shape, SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        try {
            ShaderManager.remapSpirvForSDLGPU(result.spirv(), GL20.GL_VERTEX_SHADER);
            final ByteBuffer metal = MslCrossCompile.compile(result.spirv(), GL20.GL_VERTEX_SHADER, false).code();
            try {
                final String msl = memUTF8(metal);
                assertTrue(Pattern.compile("spvFAdd\\(out\\.gl_Position\\.z,\\s*out\\.gl_Position\\.w\\)").matcher(msl).find(),
                    () -> "Metal must add clip z and w before scaling on Apple M1:\n" + msl);
            } finally {
                memFree(metal);
            }
            checkPositionMath(result.spirv().asIntBuffer(), true);
        } finally {
            memFree(result.spirv());
        }
    }

    @Test
    void runtimeAndPrewarmUseTheSamePrecisionAcrossCacheEntries(@TempDir Path directory) {
        final String vertex = """
            #version 460 core
            uniform mat4 projection;
            uniform bool enabled;
            layout(location = 5) in vec3 position;
            in vec3 offset;
            out float unrelated;
            void main() {
                unrelated = position.x * position.y;
                gl_Position = projection * vec4(enabled ? position + offset : position, 1.0);
            }
            """;
        final int type = GL20.GL_VERTEX_SHADER;
        final boolean previous = BackendOptions.precisePosition();
        ShaderManager.clearPrewarmCache();
        try {
            ShaderDiskCache.configure(directory, "clip-z");
            final var oldTransform = ShaderDiskCache.key("sdl-transform-v2").str(vertex).i(type).i(-1).i(-1);
            final var oldPrewarm = ShaderDiskCache.key("sdl-prewarm-v2").str(SpirvCompiler.toolchainId())
                .str(CrossCompileUtil.spvcId()).str(vertex).i(type).i(-1).i(-1);
            for (boolean precise : new boolean[]{true, false}) {
                setPrecision(precise);
                final var transform = ShaderManager.transformDiskKey(vertex, type, null, null);
                final var prewarm = ShaderManager.prewarmKey(vertex, type, null, null, false);
                assertNull(ShaderDiskCache.get(transform));
                assertNull(ShaderDiskCache.get(prewarm));

                final ShaderManager shaders = new ShaderManager(new Device());
                final int shader = shaders.createShader(type);
                try {
                    shaders.shaderSource(shader, vertex);
                    shaders.compileShader(shader);
                    assertTrue(shaders.isCompiled(shader), () -> shaders.getShaderInfoLog(shader));
                } finally {
                    shaders.deleteShader(shader);
                }
                ShaderManager.prewarmSpirv(vertex, type);
                final byte[] runtimeBytes = ShaderDiskCache.get(transform);
                final byte[] prewarmBytes = ShaderDiskCache.get(prewarm);
                assertNotNull(runtimeBytes);
                assertNotNull(prewarmBytes);
                final var runtime = ShaderStageSerializer.decodeTransform(runtimeBytes);
                final var stage = ShaderStageSerializer.decode(prewarmBytes);
                assertNotNull(runtime);
                assertNotNull(stage);
                assertEquals(runtime.source(), stage.source());
                assertEquals(Set.of("enabled"), runtime.boolUniforms());
                assertEquals(runtime.boolUniforms(), stage.boolUniforms());
                assertEquals(Set.of("position"), runtime.explicitVsInputs());
                assertEquals(runtime.explicitVsInputs(), Set.copyOf(stage.reflection().inputs().stream()
                    .filter(StageVariable::explicit).map(StageVariable::name).toList()));
                checkPositionMath(ByteBuffer.wrap(stage.spirv()).order(ByteOrder.nativeOrder()).asIntBuffer(), precise);
                assertNull(ShaderDiskCache.get(oldTransform), "Old clip transform key was reused");
                assertNull(ShaderDiskCache.get(oldPrewarm), "Old prewarm key was reused");
            }
        } finally {
            setPrecision(previous);
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    private static void setPrecision(boolean precise) {
        BackendOptions.latch(BackendOptions.configBackend(), BackendOptions.configDriver(), BackendOptions.configMacVulkanDriver(),
                BackendOptions.configGlVersion(), precise, BackendOptions.metalPresenter());
    }

    private static void checkPositionMath(IntBuffer words, boolean expectPrecise) {
        final Set<Integer> precise = new HashSet<>();
        final Set<Integer> matrices = new HashSet<>();
        final Set<Integer> scalarProducts = new HashSet<>();
        final Set<Integer> sums = new HashSet<>();
        final Set<Integer> halves = new HashSet<>();
        boolean scalesSum = false;
        // SPIR-V instructions follow the five-word module header.
        for (int offset = 5; offset < words.limit();) {
            final int instruction = words.get(offset);
            final int opcode = instruction & 0xffff;
            final int size = instruction >>> 16;
            assertTrue(size > 0 && offset + size <= words.limit(), "Malformed SPIR-V instruction");
            if (opcode == Spv.SpvOpDecorate && words.get(offset + 2) == Spv.SpvDecorationNoContraction) {
                precise.add(words.get(offset + 1));
            } else if (opcode == Spv.SpvOpMatrixTimesVector) {
                matrices.add(words.get(offset + 2));
            } else if (opcode == Spv.SpvOpConstant && size == 4 && words.get(offset + 3) == Float.floatToIntBits(0.5f)) {
                halves.add(words.get(offset + 2));
            } else if (opcode == Spv.SpvOpFAdd) {
                sums.add(words.get(offset + 2));
            } else if (opcode == Spv.SpvOpFMul) {
                final int left = words.get(offset + 3);
                final int right = words.get(offset + 4);
                scalesSum |= (sums.contains(left) && halves.contains(right)) || (sums.contains(right) && halves.contains(left));
                scalarProducts.add(words.get(offset + 2));
            }
            offset += size;
        }
        assertFalse(matrices.isEmpty(), "The position matrix chain must survive compilation");
        assertTrue(scalesSum, "Clip depth must scale the sum of z and w");
        for (int matrix : matrices) {
            assertEquals(expectPrecise, precise.contains(matrix), "Position matrix contraction policy");
        }
        assertTrue(scalarProducts.stream().anyMatch(id -> !precise.contains(id)),
            "The unrelated output must retain contractible multiplication");
    }
}
