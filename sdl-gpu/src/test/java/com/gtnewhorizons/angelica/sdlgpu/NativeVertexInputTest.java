package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeVertexInputTest extends MipSamplingFixture {
    @Test
    void outputBlocksRemainReadableWhenOnlyTheVertexShaderUsesThem() {
        colorTarget();
        String vertex = """
            #version 430 core
            layout(location=0) in vec2 position;
            out Scratch { flat int selector; vec2 coords; } scratch;
            out Pair { vec2 coords; } pair[2];
            out Payload { vec2 coords; } payload;
            void main() {
                gl_Position = vec4(position, 0, 1);
                scratch.selector = 1;
                scratch.coords = vec2(0.25, 0.75);
                pair[0].coords = scratch.coords;
                pair[1].coords = scratch.coords.yx;
                payload.coords = pair[scratch.selector].coords;
            }
            """;
        ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
        try {
            for (boolean useScratch : new boolean[]{false, true}) {
                int program = backend.createProgram();
                attach(program, GL20.GL_VERTEX_SHADER, vertex);
                attach(program, GL20.GL_FRAGMENT_SHADER, """
                    #version 430 core
                    in Scratch { flat int selector; vec2 coords; } scratch;
                    in Payload { vec2 coords; } payload;
                    layout(location=0) out vec4 color;
                    void main() { color = vec4(payload.coords, %s); }
                    """.formatted(useScratch ? "scratch.coords" : "gl_FragCoord.xy"));
                use(program);
                backend.clearColor(0, 0, 0, 0);
                backend.clear(GL11.GL_COLOR_BUFFER_BIT);
                assertSample(Stage.FRAGMENT, 0.75f, 0.25f, useScratch ? 0.25f : 0.5f, useScratch ? 0.75f : 0.5f);
            }
        } finally {
            ShaderManager.clearPrewarmCache();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"vec2(0.25, 0.75)", "tint + coords", "vec2(fog, tint.y * 2.0)"})
    void inactiveFragmentInputsKeepTheLinkedVaryingsAndClipDistances(String expression) {
        colorTarget();
        int program = backend.createProgram();
        boolean clip = SDLGPUGate.device().hasClipDistance();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            layout(location=5) out vec2 uv;
            out vec2 tint;
            out float fog;
            uniform float distanceToPlane;
            void main() {
                gl_Position = vec4(position, 0, 1);
                uv = vec2(0.125, 0.375);
                tint = uv;
                fog = 0.25;
                %s
            }
            """.formatted(clip ? "gl_ClipDistance[0] = distanceToPlane;" : ""));
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            in float fog;
            in vec2 tint;
            layout(location=5) in vec2 coords;
            flat in ivec2 unused[2];
            in Extra { vec4 data; } extra;
            layout(location=0) out vec4 color;
            void main() { color = vec4(%s, gl_FragCoord.xy); }
            """.formatted(expression));
        use(program);
        int plane = backend.getUniformLocation(program, "distanceToPlane");
        backend.clearColor(0, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        if (clip) {
            backend.uniform1f(plane, -1);
            assertSample(Stage.FRAGMENT, 0, 0, 0, 0);
            backend.uniform1f(plane, 1);
        }
        assertSample(Stage.FRAGMENT, 0.25f, 0.75f, 0.5f, 0.5f);
    }

    @Test
    void retypedVertexInputsKeepFragmentCoordinatesAcrossUnusedOutputs() {
        colorTarget();
        var corners = BufferUtils.createShortBuffer(6).put(new short[]{-1, -1, 3, -1, -1, 3});
        backend.bufferData(GL15.GL_ARRAY_BUFFER, corners.flip(), GL15.GL_STATIC_DRAW);
        backend.vertexAttribPointer(0, 2, GL11.GL_SHORT, false, 2 * Short.BYTES, 0);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            layout(location=1) in vec4 unusedAttribute;
            flat out vec2 scratch[2];
            out vec2 payload;
            void main() {
                gl_Position = vec4(position, 0, 1);
                scratch[0] = vec2(0.25, 0.75);
                scratch[1] = scratch[0].yx;
                payload = scratch[1];
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            in vec2 payload;
            layout(location=0) out vec4 color;
            void main() { color = vec4(payload, gl_FragCoord.xy); }
            """);
        use(program);
        assertSample(Stage.VERTEX, 0.75f, 0.25f, 0.5f, 0.5f);
    }

    @Test
    void bindingDivisorChangesSharedStateWhileAttribDivisorRebindsOnlyItsAttribute() {
        int first = backend.genVertexArrays();
        int second = backend.genVertexArrays();
        int vbo = backend.getInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        long offset = (1L << 53) + 1;
        int divisor = 0x8000_0000;
        try {
            backend.bindVertexArray(first);
            backend.bindVertexBuffer(4, vbo, offset, 0);
            backend.vertexAttribBinding(1, 4);
            backend.vertexAttribBinding(2, 4);
            backend.vertexAttribIFormat(2, 3, GL11.GL_INT, 8);
            backend.vertexBindingDivisor(4, divisor);
            assertEquals(offset, backend.getInteger64Indexed(GL43.GL_VERTEX_BINDING_OFFSET, 4));
            assertEquals(0, backend.getIntegerIndexed(GL43.GL_VERTEX_BINDING_STRIDE, 4));
            assertEquals(vbo, attrib(1, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING));
            assertEquals(divisor, attrib(1, GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR));
            assertEquals(divisor, attrib(2, GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR));

            backend.bindVertexArray(second);
            assertEquals(0, backend.getIntegerIndexed(GL43.GL_VERTEX_BINDING_DIVISOR, 4));
            assertEquals(4 * Float.BYTES, backend.getIntegerIndexed(GL43.GL_VERTEX_BINDING_STRIDE, 4));
            assertEquals(4, attrib(2, GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE));
            assertEquals(GL11.GL_FLOAT, attrib(2, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE));

            backend.bindVertexArray(first);
            backend.vertexAttribDivisor(1, 1);
            assertEquals(1, attrib(1, GL43.GL_VERTEX_ATTRIB_BINDING));
            assertEquals(1, attrib(1, GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR));
            assertEquals(4, attrib(2, GL43.GL_VERTEX_ATTRIB_BINDING));
            assertEquals(divisor, attrib(2, GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR));
            assertEquals(8, attrib(2, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET));
            assertEquals(GL11.GL_TRUE, attrib(2, GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER));

            backend.vertexAttribPointer(2, 2, GL11.GL_FLOAT, false, 0, 4);
            assertEquals(2, attrib(2, GL43.GL_VERTEX_ATTRIB_BINDING));
            assertEquals(2 * Float.BYTES, backend.getIntegerIndexed(GL43.GL_VERTEX_BINDING_STRIDE, 2));
            assertEquals(4, backend.getVertexAttribPointer(2, GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER));
            assertEquals(divisor, backend.getIntegerIndexed(GL43.GL_VERTEX_BINDING_DIVISOR, 4));
        } finally {
            backend.bindVertexArray(0);
            backend.deleteVertexArrays(first);
            backend.deleteVertexArrays(second);
        }
    }

    @Test
    void zeroStrideUsesTheSameBindingElementForEveryVertex() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=2) in float firstValue;
            layout(location=3) in float secondValue;
            out vec2 values;
            const vec2 positions[3] = vec2[](vec2(-1, -1), vec2(3, -1), vec2(-1, 3));
            void main() {
                gl_Position = vec4(positions[gl_VertexID % 3], 0, 1);
                values = vec2(firstValue, secondValue);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            in vec2 values;
            layout(location=0) out vec4 color;
            void main() { color = vec4(values, 0, 1); }
            """);
        use(program);

        int vbo = backend.getInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{0.25f, 0.75f, 0, 0, 0, 0, 0, 0}, GL15.GL_STATIC_DRAW);
        backend.bindVertexBuffer(4, vbo, 0, 0);
        for (int i = 2; i <= 3; i++) {
            backend.vertexAttribFormat(i, 1, GL11.GL_FLOAT, false, (i - 2) * Float.BYTES);
            backend.vertexAttribBinding(i, 4);
            backend.enableVertexAttribArray(i);
        }

        backend.drawArrays(GL11.GL_TRIANGLES, 3, 3);
        var pixel = BufferUtils.createByteBuffer(4 * Float.BYTES);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
        assertEquals(0.25f, pixel.getFloat(0), 1e-6f);
        assertEquals(0.75f, pixel.getFloat(Float.BYTES), 1e-6f);

        backend.disableVertexAttribArray(2);
        backend.vertexAttrib4f(2, 0.5f, 0, 0, 1);
        backend.drawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 2);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
        assertEquals(0.5f, pixel.getFloat(0), 1e-6f);
        assertEquals(0.75f, pixel.getFloat(Float.BYTES), 1e-6f);

        backend.enableVertexAttribArray(2);
        backend.bindVertexBuffer(4, vbo, Float.BYTES, 0);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
        assertEquals(0.75f, pixel.getFloat(0), 1e-6f);
        assertEquals(0f, pixel.getFloat(Float.BYTES), 1e-6f);
    }

    @Test
    void disabledIntegerInputsKeepExactBitsThroughQueryAndDraw() {
        colorTarget();
        sampledProgram(Stage.VERTEX, """
            layout(location=2) in ivec4 signedValue;
            layout(location=3) in uvec4 unsignedValue;
            """, """
            vec4(float(all(equal(signedValue, ivec4(-16777217, 2147483647, -2147483647, 1)))),
                 float(all(equal(unsignedValue, uvec4(0xffffffffu, 16777217u, 0x80000000u, 0x7fffffffu)))),
                 float(all(equal(unsignedValue, uvec4(0u, 0u, 0u, 1u)))), 1)
            """);
        backend.vertexAttribI4i(2, -16_777_217, Integer.MAX_VALUE, -Integer.MAX_VALUE, 1);
        assertSample(Stage.VERTEX, 1, 0, 1, 1);
        backend.vertexAttribI4ui(3, -1, 16_777_217, Integer.MIN_VALUE, Integer.MAX_VALUE);
        assertSample(Stage.VERTEX, 1, 1, 0, 1);

        IntBuffer ints = BufferUtils.createIntBuffer(5);
        ints.put(0, 123).position(1);
        backend.getVertexAttribIiv(2, GL20.GL_CURRENT_VERTEX_ATTRIB, ints);
        assertEquals(-16_777_217, ints.get(1));
        assertEquals(Integer.MAX_VALUE, ints.get(2));
        backend.getVertexAttribIuiv(3, GL20.GL_CURRENT_VERTEX_ATTRIB, ints);
        assertEquals(1, ints.position());
        assertEquals(123, ints.get(0));
        assertEquals(-1, ints.get(1));
        assertEquals(16_777_217, ints.get(2));
        assertEquals(Integer.MIN_VALUE, ints.get(3));

        var doubles = BufferUtils.createDoubleBuffer(4);
        backend.getVertexAttribdv(3, GL20.GL_CURRENT_VERTEX_ATTRIB, doubles);
        assertEquals(4_294_967_295.0, doubles.get(0));
        backend.getVertexAttribIuiv(0, GL20.GL_CURRENT_VERTEX_ATTRIB, ints);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        assertEquals(16_777_217, ints.get(2));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        backend.vertexAttrib4f(3, 0, 0, 0, 1);
        assertSample(Stage.VERTEX, 1, 0, 1, 1);
    }

    private int attrib(int index, int pname) {
        IntBuffer value = BufferUtils.createIntBuffer(1);
        backend.getVertexAttribi(index, pname, value);
        return value.get(0);
    }
}
