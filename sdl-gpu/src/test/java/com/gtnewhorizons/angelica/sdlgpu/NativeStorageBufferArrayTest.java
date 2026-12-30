package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeStorageBufferArrayTest extends MipSamplingFixture {
    private final int[] buffers = new int[ContextState.MAX_INDEXED_BUFFERS];

    private void bind(int slot, int... values) {
        int buffer = buffers[slot] = backend.genBuffers();
        var bytes = BufferUtils.createByteBuffer(values.length * Integer.BYTES);
        bytes.asIntBuffer().put(values);
        backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
        backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, bytes.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
        backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0, bytes);
        backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, slot, buffer);
    }

    private void assertBuffer(int slot, int... expected) {
        backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffers[slot]);
        var bytes = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, bytes);
        int[] actual = new int[expected.length];
        bytes.rewind().asIntBuffer().get(actual);
        assertArrayEquals(expected, actual, "slot " + slot);
    }

    @AfterEach
    void releaseBuffers() {
        for (int slot = 0; slot < buffers.length; slot++) {
            if (buffers[slot] == 0) continue;
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, slot, 0);
            backend.deleteBuffers(buffers[slot]);
            buffers[slot] = 0;
        }
        ShaderManager.clearPrewarmCache();
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void unboundBlocksStartAtZeroAlongsideSamplersAndBlockArrays(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_R32F, 2, 1);
        bind(0, 31);
        bind(1, 47);
        String source = """
            layout(binding=0) uniform sampler2D source;
            layout(std430) readonly buffer Input { int value; } data[2];
            layout(std430) readonly buffer Single { int value; } one;
            layout(std430) readonly buffer Anonymous { int scalar; };
            ivec4 values() { return ivec4(textureSize(source, 0).x, one.value, data[1].value, scalar); }
            """;
        if (stage == Stage.COMPUTE) {
            bind(7, 0, 0, 0, 0);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, "#version 460 core\n" + source + """
                layout(local_size_x=1) in;
                layout(std430, binding=7) buffer Output { ivec4 result; };
                void main() { result = values(); }
                """);
            use(program);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertBuffer(7, 2, 31, 47, 31);
        } else {
            sampledProgram(stage, source, "vec4(values())");
            assertSample(stage, 2, 31, 47, 31);
        }
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void scopedStoresPublishSignedAndUnsignedValuesAcrossStorageBlocks() {
        bind(0, -17, 2);
        bind(1, 13, 5);
        bind(2, 0, 0);
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(local_size_x=1) in;
            layout(std430,binding=0) coherent buffer Grid { int count; uint bits; } grid[2];
            layout(std430,binding=2) buffer Output { int previous; uint stored; };
            void main() {
                int n = atomicLoad(grid[0].count, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                atomicStore(grid[1].count, n, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsRelease);
                atomicStore(grid[1].bits, bitfieldInsert(grid[0].bits, 1u, 31, 1), gl_ScopeWorkgroup,
                    gl_StorageSemanticsNone, gl_SemanticsRelaxed);
                previous = atomicCompSwap(grid[0].count, n, 0);
                stored = atomicExchange(grid[1].bits, 19u);
            }
            """);
        use(program);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        assertBuffer(0, 0, 2);
        assertBuffer(1, -17, 19);
        assertBuffer(2, -17, 0x80000002);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void writesToTheDefaultSlotReachAliasedComputeAndGraphicsReaders() {
        colorTarget();
        bind(0, 5, 7, 9);
        bind(1, 11, 13, 17);
        String blocks = """
            layout(std430) coherent readonly buffer Reader { int values[]; } src;
            layout(std430) coherent buffer Writer { int value; int rest[]; } dst;
            """;
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, "#version 460 core\n" + blocks + """
            layout(local_size_x=1) in;
            void main() {
                dst.value = src.values[1] + 10;
                memoryBarrierBuffer();
                dst.rest[0] = src.values[0] + src.values.length();
            }
            """);
        use(program);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        for (Stage stage : new Stage[]{Stage.VERTEX, Stage.FRAGMENT}) {
            sampledProgram(stage, blocks, "vec4(src.values[0], dst.rest[0], src.values.length(), dst.rest.length())");
            assertSample(stage, 17, 20, 3, 2);
        }
        assertBuffer(0, 17, 20, 9);
        assertBuffer(1, 11, 13, 17);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void arrayElementAndTwoWritersShareOneSlotAcrossRangeChanges() {
        bind(2, 5, 7, 9);
        bind(3, 11, 13, 17, 19, 23);
        bind(7, 0, 0, 0, 0);
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 460 core
            layout(local_size_x=1) in;
            layout(std430, binding=2) coherent readonly buffer Reader { int values[]; } src[2];
            layout(std430, binding=3) coherent buffer Counter { int value; int rest[]; } dst;
            layout(std430, binding=3) coherent writeonly buffer Mirror { int values[]; } mirror;
            layout(std430, binding=7) buffer Output { ivec4 result; };
            uniform int slot;
            void main() {
                int count = src[slot].values.length();
                result = ivec4(0, 0, count, src[1-slot].values.length());
                if (count < 2) return;
                result.x = atomicAdd(dst.value, src[1-slot].values[0]);
                memoryBarrierBuffer();
                result.y = src[slot].values[0];
                mirror.values[1] = result.y + dst.rest.length();
            }
            """);
        use(program);
        backend.uniform1i(backend.getUniformLocation(program, "slot"), 1);
        dispatchAndRead(11, 16, 5, 3);
        assertBuffer(3, 16, 20, 17, 19, 23);

        backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, buffers[3], 0, 3 * Integer.BYTES);
        backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffers[3], 2 * Integer.BYTES, 3 * Integer.BYTES);
        dispatchAndRead(17, 33, 3, 3);
        assertBuffer(3, 16, 20, 33, 35, 23);

        backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, buffers[2]);
        backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffers[3], 0, 1);
        dispatchAndRead(0, 0, 0, 3);
        backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, buffers[3]);
        dispatchAndRead(16, 21, 5, 3);
        assertBuffer(3, 21, 25, 33, 35, 23);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    private void dispatchAndRead(int... expected) {
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        assertBuffer(7, expected);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void readsNestedInstancesAndTheirOwnRuntimeLengths(Stage stage) {
        colorTarget();
        bind(1, 1, 2);
        bind(2, 3, 4, 5);
        bind(3, 6, 7, 8, 9);
        bind(4, 10, 11, 12, 13, 14);
        bind(5, 17, 19);
        bind(7, 23);
        int program = sampledProgram(stage, """
            const int width = 2;
            layout(std430, binding=1) readonly buffer Input { int v[]; } data[width][width];
            layout(std430, binding=5) readonly buffer Single { int v[]; } singleInput[1];
            layout(std430, binding=7) readonly buffer Following { int scalar; } following;
            uniform int row;
            """, """
            vec4(data[0][0].v[1], data[row][1-row].v[0],
                data[row][1-row].v.length() + singleInput[0].v.length(),
                data[1][1].v[0] + following.scalar)
            """);
        int row = backend.getUniformLocation(program, "row");
        backend.uniform1i(row, 0);
        assertSample(stage, 2, 3, 5, 33);
        backend.uniform1i(row, 1);
        assertSample(stage, 2, 6, 6, 33);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void dynamicStoresAndAtomicsEvaluateTheOriginalIndicesOnce() {
        bind(2, 3, 4);
        bind(3, 5, 6, 7);
        bind(5, 20, 0, 0, 0, 0, 0);
        bind(6, 30, 0, 0, 0, 0, 0, 0);
        int program = backend.createProgram();
        String source = """
            #version 460 core
            layout(local_size_x=1) in;
            layout(std430, binding=2) readonly buffer Source { int values[]; } src[2];
            layout(std430, binding=5) coherent buffer Target { int total; int results[]; } dst[2];
            int take(inout int index) { return index++; }
            void main() {
                int slot = int(gl_WorkGroupID.x);
                int i = slot, j = 0;
                int inputValue = src[take(i)].values[j++];
                int before = atomicAdd(dst[slot].total, inputValue);
                dst[slot].results[0] = before;
                dst[slot].results[j++] = i;
                dst[slot].results[j] = dst[slot].results.length();
                for (int k = 0; k < 3 && k < src[slot].values.length(); ++k)
                    dst[slot].results[3] += src[slot].values[k];
                dst[slot].results[4] = atomicCompSwap(dst[slot].total, before + inputValue, 100 + slot);
            }
            """;
        ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
        attach(program, GL43.GL_COMPUTE_SHADER, source);
        use(program);
        backend.dispatchCompute(2, 1, 1);
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        assertBuffer(5, 100, 20, 1, 5, 7, 23);
        assertBuffer(6, 101, 30, 2, 6, 18, 35, 0);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void storageRangesSharingOneBufferRetainTheirOffsetsAndLengths() {
        bind(2, 1, 2, 3, 4, 5, 6);
        backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffers[2], Integer.BYTES, 3 * Integer.BYTES);
        try {
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 460 core
                layout(local_size_x=1) in;
                layout(std430, binding=2) coherent buffer Data { int v[]; } data[2];
                uniform int slot;
                void main() {
                    data[slot].v[0] = data[1-slot].v[2] + data[slot].v.length();
                    memoryBarrierBuffer();
                    data[0].v[3] = data[slot].v[0] + data[0].v.length();
                }
                """);
            use(program);
            backend.uniform1i(backend.getUniformLocation(program, "slot"), 1);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertBuffer(2, 1, 6, 3, 12, 5, 6);
        } finally {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, 0);
        }
    }

    @Test
    void aliasedSamplerAndImageRetainStorageArraySlots() {
        int image = images(GL30.GL_R32F);
        bind(2, 3);
        bind(3, 7);
        backend.bindImageTexture(0, image, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
        try {
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 460 core
                layout(local_size_x=1) in;
                uniform sampler2D history;
                layout(binding=0, r32f) coherent uniform image2D dst;
                layout(std430, binding=2) coherent readonly buffer Input { int value; } data[2];
                layout(std430, binding=3) coherent buffer Shared { int value; } counter;
                void main() {
                    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                    imageStore(dst, p, vec4(4));
                    if (p.x == 1) counter.value += 2;
                    memoryBarrierBuffer();
                    memoryBarrierImage();
                    imageStore(dst, p, texelFetch(history, p, 0) + vec4(data[p.x].value));
                }
                """);
            use(program);
            backend.dispatchCompute(2, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            var pixels = BufferUtils.createByteBuffer(8 * 8 * Float.BYTES);
            backend.getTextureImage(image, 0, GL11.GL_RED, GL11.GL_FLOAT, pixels);
            assertEquals(7, pixels.getFloat(0));
            assertEquals(13, pixels.getFloat(Float.BYTES));
            assertBuffer(3, 9);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
        }
    }

    @Test
    void convertedVertexAttributesAndLogicOperationsUseTheBaseArrays() {
        bind(2, 0);
        bind(3, 1);
        int target = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, target, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        backend.clearColor(0, 0, 1, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        var positions = BufferUtils.createShortBuffer(6).put(new short[]{-1, -1, 3, -1, -1, 3});
        backend.bufferData(GL15.GL_ARRAY_BUFFER, positions.flip(), GL15.GL_STATIC_DRAW);
        backend.vertexAttribPointer(0, 2, GL11.GL_SHORT, false, 4, 0);
        int program = backend.createProgram();
        String common = """
            #version 460 core
            layout(std430, binding=2) readonly buffer Input { int value; } data[2];
            uniform int slot;
            """;
        attach(program, GL20.GL_VERTEX_SHADER, common + """
            layout(location=0) in vec2 position;
            flat out float red;
            void main() {
                gl_Position = vec4(position, 0, 1);
                red = data[slot].value;
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, common + """
            flat in float red;
            layout(location=0) out vec4 color;
            void main() { color = vec4(red, data[1-slot].value, 0, 1); }
            """);
        use(program);
        backend.uniform1i(backend.getUniformLocation(program, "slot"), 1);
        backend.enable(GL11.GL_COLOR_LOGIC_OP);
        backend.logicOp(GL11.GL_OR);
        try {
            assertSample(Stage.FRAGMENT, 1, 0, 1, 1);
        } finally {
            backend.logicOp(GL11.GL_COPY);
            backend.disable(GL11.GL_COLOR_LOGIC_OP);
        }
    }

    @Test
    void geometryReservesEveryArraySlotBeforeAllocatingPrivateBuffers() {
        colorTarget();
        int base = ContextState.MAX_INDEXED_BUFFERS - 2;
        bind(base, 11, 13);
        bind(base + 1, 17, 19, 23);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            layout(location=0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        String source = """
            #version 460 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            layout(std430, binding=%d) coherent readonly buffer Input { int v[]; } data[2];
            layout(std430, binding=%d) coherent buffer Output { int v[]; } dst;
            flat out vec4 result;
            void main() {
                int last = gl_PrimitiveIDIn + 1;
                dst.v[1] += 1;
                memoryBarrierBuffer();
                for (int i = 0; i < 3; ++i) {
                    gl_Position = gl_in[i].gl_Position;
                    result = vec4(data[0].v[1], data[last].v[0], data[last].v.length(), data[1].v[2]);
                    EmitVertex();
                }
            }
            """.formatted(base, base);
        ShaderManager.prewarmSpirv(source, GL32.GL_GEOMETRY_SHADER);
        attach(program, GL32.GL_GEOMETRY_SHADER, source);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            flat in vec4 result;
            layout(location=0) out vec4 color;
            void main() { color = result; }
            """);
        use(program);
        assertSample(Stage.FRAGMENT, 14, 17, 3, 23);
        assertBuffer(base, 11, 14);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }
}
