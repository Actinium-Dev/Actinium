package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.util.spvc.Spv;

import java.nio.IntBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClipZRemapTest {

    private static final String VERTEX = """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        void main() {
            gl_Position = vec4(a_Position, 1.0);
        }
        """;

    private static final String GEOMETRY = """
        #version 460 core
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 4) out;
        layout(location = 0) in vec4 v_Color[];
        layout(location = 0) out vec4 g_Color;
        void main() {
            for (int i = 0; i < 3; i++) {
                gl_Position = gl_in[i].gl_Position;
                g_Color = v_Color[i];
                EmitVertex();
            }
            gl_Position = gl_in[0].gl_Position;
            if (v_Color[0].a > 0.5) EmitVertex();
            EndPrimitive();
        }
        """;

    private static final String GEOMETRY_STREAM = """
        #version 460 core
        layout(points) in;
        layout(points, max_vertices = 1) out;
        layout(location = 0, stream = 1) out float value;
        void main() {
            gl_Position = gl_in[0].gl_Position;
            value = gl_Position.x;
            EmitStreamVertex(1);
            EndStreamPrimitive(1);
        }
        """;

    static Stream<Arguments> stages() {
        final String early = """
            #version 460 core
            layout(location = 0) in vec4 position;
            void main();
            void main() {
                gl_Position = position;
                if (position.x > 0.0) return;
                gl_Position.x = 1.0;
            }
            """;
        return Stream.of(
            Arguments.of("vertex", ShaderType.VERTEX, VERTEX, Spv.SpvOpReturn, 1),
            Arguments.of("early return", ShaderType.VERTEX, early.replace("void main();", ""), Spv.SpvOpReturn, 1),
            Arguments.of("early return with prototype", ShaderType.VERTEX, early, Spv.SpvOpReturn, 1),
            Arguments.of("return in helper", ShaderType.VERTEX,
                VERTEX.replace("void main()", "vec3 twice(vec3 v) { return v * 2.0; }\nvoid main()")
                    .replace("vec4(a_Position,", "vec4(twice(a_Position),"), Spv.SpvOpReturn, 1),
            Arguments.of("geometry", ShaderType.GEOMETRY, GEOMETRY, Spv.SpvOpEmitVertex, 2),
            Arguments.of("geometry stream", ShaderType.GEOMETRY, GEOMETRY_STREAM, Spv.SpvOpEmitStreamVertex, 1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stages")
    void remapRunsBeforeEveryEmittedPosition(String name, ShaderType stage, String source, int emitOpcode, int emits) {
        final String transformed = ShaderTransform.applyPrewarmTransformsFull(optionsFor(stage), source, stage.id, null, null).source();
        final SpirvCompiler.Result r = SpirvCompiler.compile(transformed, ShaderTransform.shaderKindFor(stage.id),
            "clipz-" + name, SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(r.spirv(), r.error());
        try {
            assertRemapsBeforeEmits(r.spirv().asIntBuffer(), emitOpcode, emits);
        } finally {
            memFree(r.spirv());
        }
    }

    private static TransformOptions optionsFor(ShaderType clipZStage) {
        return new TransformOptions(true, true, true, 16, 8, true, SpirvCompiler.Options.vulkanForced460Core(),
            clipZStage, Set.of(), Set.of(), Set.of());
    }

    private static void assertRemapsBeforeEmits(IntBuffer words, int emitOpcode, int expectedEmits) {
        final Set<Integer> halves = new HashSet<>();
        final Set<Integer> sums = new HashSet<>();
        final Set<Integer> remaps = new HashSet<>();
        boolean depthStored = false;
        int entryPoint = 0;
        int function = 0;
        int emits = 0;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            final int opcode = SpirvWords.opcode(words, i);
            if (opcode == Spv.SpvOpEntryPoint) entryPoint = words.get(i + 2);
            if (opcode == Spv.SpvOpFunction) function = words.get(i + 2);
            if (opcode == emitOpcode && function == entryPoint) {
                assertTrue(depthStored, "Each position must have remapped depth before emission");
                depthStored = false;
                emits++;
                continue;
            }
            switch (opcode) {
                case Spv.SpvOpConstant -> {
                    if (SpirvWords.length(words.get(i)) == 4 && words.get(i + 3) == Float.floatToIntBits(0.5f)) {
                        halves.add(words.get(i + 2));
                    }
                }
                case Spv.SpvOpFAdd -> sums.add(words.get(i + 2));
                case Spv.SpvOpFMul -> {
                    final int left = words.get(i + 3);
                    final int right = words.get(i + 4);
                    if ((halves.contains(left) && sums.contains(right)) || (halves.contains(right) && sums.contains(left))) {
                        remaps.add(words.get(i + 2));
                    }
                }
                case Spv.SpvOpStore -> depthStored = remaps.contains(words.get(i + 2));
                case Spv.SpvOpLabel -> depthStored = false;
                default -> { }
            }
        }
        assertEquals(expectedEmits, emits);
        assertEquals(emits, remaps.size());
    }
}
