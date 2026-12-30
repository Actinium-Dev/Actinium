package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeVertexStorageDrawTest extends MipSamplingFixture {
    private static final int SSBO = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final String VERSION = "#version 460 core\n";
    private static final String BUFFER = "layout(std430, binding=0) buffer Values { int bits[]; };\n";
    private static final String POSITION = "gl_Position=vec4(vec2((gl_VertexID<<1)&2,gl_VertexID&2)*2.0-1.0,0,1);";
    private static final String OUTPUT = "layout(location=0) flat out int value;\n";
    private static final String FRAGMENT = """
        layout(location=0) out vec4 color;
        layout(location=0) flat in int value;
        void main() { color=vec4(value); }
        """;

    private final List<Integer> buffers = new ArrayList<>();
    private int storage;

    @BeforeAll
    static void capabilities() {
        RenderSystem.initializeGlslCapabilityForTesting(460);
    }

    private int buffer(int target, int... values) {
        int id = backend.genBuffers();
        buffers.add(id);
        backend.bindBuffer(target, id);
        backend.bufferData(target, values, GL15.GL_DYNAMIC_DRAW);
        return id;
    }

    private int program(String vertex, int... values) {
        return program(vertex, FRAGMENT, values);
    }

    private int program(String vertex, String fragment, int... values) {
        colorTarget();
        backend.clearColor(0, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        if (values.length > 0) {
            storage = buffer(SSBO, values);
            backend.bindBufferBase(SSBO, 0, storage);
        }
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERSION + vertex);
        attach(program, GL20.GL_FRAGMENT_SHADER, VERSION + fragment);
        use(program);
        return program;
    }

    @AfterEach
    void release() {
        backend.bindBufferBase(SSBO, 0, 0);
        backend.bindBufferBase(SSBO, 1, 0);
        buffers.forEach(backend::deleteBuffers);
        buffers.clear();
    }

    private void check(float left, float right, int... expected) {
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT
            | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        if (expected.length > 0) {
            backend.bindBuffer(SSBO, storage);
            var bytes = BufferUtils.createByteBuffer(Integer.BYTES * expected.length);
            backend.getBufferSubData(SSBO, 0, bytes);
            int[] actual = new int[expected.length];
            bytes.rewind().asIntBuffer().get(actual);
            assertArrayEquals(expected, actual);
        }
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(left, pixels.get(0), .0001f);
        assertEquals(right, pixels.get(4), .0001f);
    }

    @Test
    void readsBeforeAndAfterStoreObserveTheSameInvocation() {
        program(BUFFER + OUTPUT + """
            void main() {
                int previous = bits[gl_VertexID];
                bits[gl_VertexID] = previous + 5;
                value = previous * 10 + bits[gl_VertexID];
            """ + POSITION + "}", 2, 2, 2);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        check(27, 27, 7, 7, 7);
    }

    @Test
    void imageAtomicResultControlsThePositionAndVarying() {
        int[] textures = new int[2];
        for (int i = 0; i < textures.length; i++) {
            textures[i] = texture(TARGET);
            int value = i + 1;
            backend.texImage2D(TARGET, 0, GL30.GL_R32UI, 3, 1, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT,
                BufferUtils.createByteBuffer(12).putInt(value).putInt(value).putInt(value).flip());
            backend.bindImageTexture(i, textures[i], 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        }
        try {
            int program = program(OUTPUT + """
                layout(binding=0, r32ui) uniform uimage2D counter[2];
                uniform int choice;
                void main() {
                    value = int(imageAtomicAdd(((counter)[choice]), ivec2(gl_VertexID,0), 1u));
                """ + POSITION + "if (value != 2) gl_Position.x += 10.0; }");
            backend.uniform1i(backend.getUniformLocation(program, "choice"), 1);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            check(2, 2);
            for (int i = 0; i < textures.length; i++) {
                var read = BufferUtils.createIntBuffer(3);
                backend.bindTexture(TARGET, textures[i]);
                backend.getTexImage(TARGET, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, read);
                int[] values = new int[3];
                read.rewind().get(values);
                assertArrayEquals(i == 0 ? new int[]{1, 1, 1} : new int[]{3, 3, 3}, values);
            }
        } finally {
            for (int i = 0; i < textures.length; i++)
                backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        }
    }

    @Test
    void repeatedIndicesAcrossRestartExecuteOncePerInstance() {
        program(BUFFER + OUTPUT + """
            layout(location=0) in vec2 position;
            layout(location=1) in int tag;
            void main() {
                int slot = gl_VertexID - gl_BaseVertex + gl_InstanceID * 3;
                int n = atomicAdd(bits[slot], 1);
                value = n + gl_BaseVertex + gl_BaseInstance + gl_InstanceID + tag;
                vec2 p = position * vec2(0.5,1) + vec2(-0.5 + float(gl_InstanceID),0);
                gl_Position = vec4(p,0,1);
                if (n != 2) gl_Position.x += 10.0;
            }
            """, 2, 2, 2, 2, 2, 2);
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{4, 4, -1, -1, 3, -1, -1, 3}, GL15.GL_STATIC_DRAW);
        buffer(GL15.GL_ARRAY_BUFFER, 11, 22, 33, 44);
        backend.enableVertexAttribArray(1);
        backend.vertexAttribIPointer(1, 1, GL11.GL_INT, Integer.BYTES, 0);
        backend.vertexAttribDivisor(1, 2);
        buffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 88, 0, 1, 2, -1, 0, 1, 2, 99);
        backend.enable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        try {
            backend.drawElementsInstancedBaseVertexBaseInstance(GL11.GL_TRIANGLE_STRIP, 7, GL11.GL_UNSIGNED_INT,
                Integer.BYTES, 2, 1, 2);
            check(38, 39, 3, 3, 3, 3, 3, 3);
        } finally {
            backend.disable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        }
    }

    @Test
    void primitiveIdsRestartPerInstanceAndContinuePastRestartIndices() {
        program(BUFFER + OUTPUT + """
            void main() {
                int i = gl_VertexID % 3;
                value = gl_InstanceID;
                atomicAdd(bits[gl_VertexID + 6 * gl_InstanceID], 1);
                gl_Position = vec4(vec2((i<<1)&2, i&2)*2.0-1.0,0,1);
            }
            """, """
            layout(location=0) flat in int value;
            layout(location=0) out vec4 color;
            void main() {
                if (int(gl_FragCoord.x) != value) discard;
                color = vec4(gl_PrimitiveID + 1 + value * 10);
            }
            """, new int[12]);
        buffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, 1, 2, -1, 3, 4, 5);
        backend.enable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        try {
            backend.drawElementsInstanced(GL11.GL_TRIANGLES, 7, GL11.GL_UNSIGNED_INT, 0, 2);
            check(2, 12, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
        } finally {
            backend.disable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        }
    }

    @Test
    void pointsAndLinesUseTheCurrentTopology() {
        int program = program(BUFFER + OUTPUT + """
            uniform float width;
            void main() {
                value = atomicAdd(bits[gl_VertexID], 1);
                gl_Position = vec4((float(gl_VertexID)*2.0-1.0)*width,0,0,1);
                gl_PointSize = 1.0;
            }
            """, 3, 3);
        int width = backend.getUniformLocation(program, "width");
        backend.uniform1f(width, .5f);
        backend.drawArrays(GL11.GL_POINTS, 0, 2);
        check(3, 3, 4, 4);
        backend.uniform1f(width, 1.0f);
        backend.drawArrays(GL11.GL_LINES, 0, 2);
        check(4, 4, 5, 5);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL32.GL_LINES_ADJACENCY, GL32.GL_LINE_STRIP_ADJACENCY,
        GL32.GL_TRIANGLES_ADJACENCY, GL32.GL_TRIANGLE_STRIP_ADJACENCY})
    void onlyRasterizedVerticesExecuteWithoutAGeometryShader(int mode) {
        int[] counts = switch (mode) {
            case GL32.GL_LINES_ADJACENCY -> new int[]{0, 1, 1, 0};
            case GL32.GL_LINE_STRIP_ADJACENCY -> new int[]{0, 1, 1, 1, 0};
            case GL32.GL_TRIANGLES_ADJACENCY -> new int[]{1, 0, 1, 0, 1, 0};
            default -> new int[]{1, 0, 1, 0, 1, 0, 1, 0};
        };
        String positions = switch (mode) {
            case GL32.GL_LINES_ADJACENCY -> "vec2(float(i)*2.0-3.0,0)";
            case GL32.GL_LINE_STRIP_ADJACENCY -> "vec2(float(i)-2.0,0)";
            case GL32.GL_TRIANGLES_ADJACENCY -> "vec2(i&2,(i>>1)&2)*2.0-1.0";
            default -> "vec2((i>>1)&1,(i>>2)&1)*2.0-1.0";
        };
        program(BUFFER + """
            void main() {
                int i = gl_VertexID;
                atomicAdd(bits[i], 1);
                gl_Position = vec4(%s, 0, 1);
            }
            """.formatted(positions), """
            layout(location=0) out vec4 color;
            void main() { color = vec4(gl_PrimitiveID + 1); }
            """, new int[counts.length]);
        backend.drawArrays(mode, 0, counts.length);
        boolean strip = mode == GL32.GL_LINE_STRIP_ADJACENCY || mode == GL32.GL_TRIANGLE_STRIP_ADJACENCY;
        check(1, strip ? 2 : 1, counts);
    }

    @Test
    void fullscreenStripAndFanInterpolateVertexResults() {
        int program = program(BUFFER + """
            uniform int fan;
            out Data { float shade; } v;
            void main() {
                int i = gl_VertexID - 2;
                int x = fan != 0 && i >= 2 ? 1 - (i & 1) : i & 1;
                v.shade = float(atomicAdd(bits[i], 1)) + 4.0 * x;
                gl_Position = vec4(vec2(x, i>>1)*2.0-1.0, 0, 1);
            }
            """, """
            in Data { float shade; } interpolated;
            layout(location=0) out vec4 color;
            void main() { color = vec4(interpolated.shade); }
            """, 2, 2, 2, 2);
        int fan = backend.getUniformLocation(program, "fan");
        backend.uniform1i(fan, 0);
        backend.drawArrays(GL11.GL_TRIANGLE_STRIP, 2, 4);
        check(3, 5, 3, 3, 3, 3);
        backend.uniform1i(fan, 1);
        backend.drawArrays(GL11.GL_TRIANGLE_FAN, 2, 4);
        check(4, 6, 4, 4, 4, 4);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void indirectDrawsUseGpuCommandsAndSkipEmptyDraws(boolean indexed) {
        int graphics = program(BUFFER + OUTPUT + """
            void main() {
                int i = gl_VertexID % 3;
                value = atomicAdd(bits[gl_VertexID], 1) + gl_DrawID + gl_BaseInstance + gl_BaseVertex;
                gl_Position = vec4(vec2((i<<1)&2, i&2)*2.0-1.0,0,1);
            }
            """, 2, 2, 2, 2, 2, 2);
        int commands = buffer(SSBO, new int[15]);
        backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
        buffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 99, 0, 1, 2);
        int generator = backend.createProgram();
        attach(generator, GL43.GL_COMPUTE_SHADER, VERSION + """
            layout(local_size_x=1) in;
            layout(std430, binding=1) buffer Draws { int commands[]; };
            void main() {
                int values[15] = int[](%s);
                for (int i=0; i<15; i++) commands[i] = values[i];
            }
            """.formatted(indexed ? "3,1,1,0,1, 0,1,1,0,0, 3,1,1,3,2" : "3,1,0,1,0, 0,1,0,0,0, 3,1,3,2,0"));
        use(generator);
        backend.bindBufferBase(SSBO, 1, commands);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL42.GL_COMMAND_BARRIER_BIT);
        backend.useProgram(graphics);
        if (indexed) backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0, 3, 0);
        else backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, 0, 3, 5 * Integer.BYTES);
        int last = indexed ? 9 : 6;
        check(last, last, 3, 3, 3, 3, 3, 3);
    }

    @Test
    void samplerRebindingAndAliasedRangesReachTheOriginalVertexInvocation() {
        int program = program(BUFFER + OUTPUT + """
            layout(binding=1, std430) readonly buffer Input { int source[]; };
            layout(binding=1) uniform sampler2D tex[2];
            uniform int selected;
            void main() {
                bits[gl_VertexID] += int(texelFetch(tex[selected], ivec2(0), 0).r);
                value = source[gl_VertexID];
            """ + POSITION + "}", 99, 2, 2, 2, 98);
        for (int i = 1; i <= 2; i++) {
            backend.activeTexture(GL13.GL_TEXTURE0 + i);
            texture(TARGET);
            backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(4).putFloat(i).flip());
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
        backend.bindBufferRange(SSBO, 0, storage, Integer.BYTES, 3 * Integer.BYTES);
        backend.bindBufferRange(SSBO, 1, storage, Integer.BYTES, 3 * Integer.BYTES);
        backend.uniform1i(backend.getUniformLocation(program, "selected"), 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        check(4, 4, 99, 4, 4, 4, 98);
        backend.uniform1i(backend.getUniformLocation(program, "tex[1]"), 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        check(5, 5, 99, 5, 5, 5, 98);
    }
}
