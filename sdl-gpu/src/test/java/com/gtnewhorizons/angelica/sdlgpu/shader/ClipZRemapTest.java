package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;

import java.nio.IntBuffer;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memFree;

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
            final IntBuffer words = result.spirv().asIntBuffer();
            final Set<Integer> precise = new HashSet<>();
            final Set<Integer> matrices = new HashSet<>();
            final Set<Integer> scalarProducts = new HashSet<>();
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
                } else if (opcode == Spv.SpvOpFMul) {
                    scalarProducts.add(words.get(offset + 2));
                }
                offset += size;
            }
            assertFalse(matrices.isEmpty(), "The position matrix chain must survive compilation");
            assertTrue(precise.containsAll(matrices), "Every position matrix product must prevent contraction");
            assertTrue(scalarProducts.stream().anyMatch(id -> !precise.contains(id)),
                "The unrelated output must retain contractible multiplication");
        } finally {
            memFree(result.spirv());
        }
    }
}
