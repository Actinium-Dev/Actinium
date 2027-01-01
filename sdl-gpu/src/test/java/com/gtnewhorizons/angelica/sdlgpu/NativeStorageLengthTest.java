package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeStorageLengthTest extends MipSamplingFixture {
    enum Source { MUTABLE_SIZE, MUTABLE_DATA, IMMUTABLE_SIZE, IMMUTABLE_DATA, NAMED_SIZE, NAMED_DATA, INVALIDATE, TAIL }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void anIncompleteFirstElementDoesNotIncreaseArrayLength(int bytes) {
        int storage = backend.genBuffers();
        try {
            colorTarget();
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, storage);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, bytes, GL15.GL_DYNAMIC_DRAW);
            assertEquals(bytes, backend.getBoundBufferSize(GL_SHADER_STORAGE_BUFFER));
            for (Stage stage : Stage.values()) {
                sampledProgram(stage, "layout(std430,binding=3) readonly buffer Values { int items[]; };",
                    "vec4(float(items.length()), 1.0, 2.0, 3.0)");
                assertSample(stage, 0, 1, 2, 3);
            }
        } finally {
            backend.deleteBuffers(storage);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void arrayQueriesFollowReboundRangesAndOtherDescriptors(Stage stage) {
        int full = backend.genBuffers();
        int empty = backend.genBuffers();
        try {
            colorTarget();
            texture(TARGET);
            backend.texStorage2D(TARGET, 1, GL30.GL_RGBA32F, 2, 1);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, empty);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 0L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, full);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 19L, GL15.GL_DYNAMIC_DRAW);
            sampledProgram(stage, """
                layout(binding=0) uniform sampler2D source;
                layout(std430,binding=31) readonly buffer First { int a[]; };
                layout(std430,binding=2) readonly buffer Second { int b[]; };
                """, "vec4(a.length(), b.length(), textureSize(source, 0))");
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 31, empty);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, full, 4, 12);
            assertSample(stage, 0, 3, 2, 1);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 31, full);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, full, 8, 1);
            assertSample(stage, 4, 0, 2, 1);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 31, full, 4, 2);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, full, 16, 32);
            assertSample(stage, 0, 0, 2, 1);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 31, full);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, full, 4, 12);
            assertSample(stage, 4, 3, 2, 1);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 31, empty);
            assertSample(stage, 0, 3, 2, 1);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(empty);
            backend.deleteBuffers(full);
        }
    }

    @Test
    void computeBatchRechecksReadBindingsAndWritableLengths() {
        int full = backend.genBuffers();
        int empty = backend.genBuffers();
        int scratch = backend.genBuffers();
        int output = backend.genBuffers();
        int commands = backend.genBuffers();
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, scratch);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 2L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, empty);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 3L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, full);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 12L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, output);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 16L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, commands);
            backend.bufferData(GL43.GL_DISPATCH_INDIRECT_BUFFER, new int[]{1, 1, 1}, GL15.GL_STATIC_DRAW);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430,binding=2) readonly buffer First { int src[]; };
                layout(std430,binding=3) buffer Second { int tmp[]; };
                layout(std430,binding=5) buffer Result { int dst[]; };
                uniform int index;
                void main() {
                    if (tmp.length() > 0) tmp[0] = index;
                    dst[index] = src.length() + 10 * tmp.length() + 100 * dst.length();
                }
                """);
            use(program);
            int index = backend.getUniformLocation(program, "index");
            backend.beginComputeDispatchBatch();
            try {
                for (int i = 0; i < 4; i++) {
                    backend.uniform1i(index, i);
                    backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, i == 1 || i == 3 ? empty : full);
                    if (i == 3) backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, full);
                    if (i == 1) backend.dispatchComputeIndirect(0);
                    else backend.dispatchCompute(1, 1, 1);
                }
            } finally {
                backend.endComputeDispatchBatch();
            }
            var bytes = BufferUtils.createByteBuffer(16);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, output);
            backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, bytes);
            int[] actual = new int[4];
            bytes.rewind().asIntBuffer().get(actual);
            assertArrayEquals(new int[]{403, 400, 403, 430}, actual);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(commands);
            backend.deleteBuffers(output);
            backend.deleteBuffers(scratch);
            backend.deleteBuffers(empty);
            backend.deleteBuffers(full);
        }
    }

    @Test
    void relinkingAcrossDrawAndComputeStagesUsesTheCurrentStorageLayout() {
        int full = backend.genBuffers();
        int tiny = backend.genBuffers();
        try {
            colorTarget();
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, tiny);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 3L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, full);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 20L, GL15.GL_DYNAMIC_DRAW);
            int program = sampledProgram(Stage.VERTEX, "layout(std430,binding=3) readonly buffer First { int a[]; };",
                "vec4(a.length(), 1, 2, 3)");
            assertSample(Stage.VERTEX, 0, 1, 2, 3);
            int[] graphics = new int[backend.getProgrami(program, GL20.GL_ATTACHED_SHADERS)];
            backend.getAttachedShaders(program, null, graphics);
            for (int shader : graphics) backend.detachShader(program, shader);
            int compute = attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430,binding=0) buffer Result { vec4 result; };
                layout(std430,binding=4) readonly buffer Second { int b[]; };
                void main() { result = vec4(1, b.length(), 2, 3); }
                """);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program));
            assertSample(Stage.COMPUTE, 1, 5, 2, 3);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, tiny);
            assertSample(Stage.COMPUTE, 1, 0, 2, 3);
            backend.detachShader(program, compute);
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                layout(location=0) in vec2 position;
                void main() { gl_Position = vec4(position, 0, 1); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(std430,binding=3) readonly buffer Third { int c[]; };
                layout(location=0) out vec4 color;
                void main() { color = vec4(1, 2, c.length(), 3); }
                """);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program));
            assertSample(Stage.FRAGMENT, 1, 2, 0, 3);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, full);
            assertSample(Stage.FRAGMENT, 1, 2, 5, 3);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(tiny);
            backend.deleteBuffers(full);
        }
    }

    @Test
    void convertedVertexInputsAndPackedOutputsKeepBothStagesLengths() {
        int storage = backend.genBuffers();
        try {
            int target = texture(TARGET);
            backend.texStorage2D(TARGET, 1, GL33.GL_RGB10_A2UI, 2, 1);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, target, 0);
            backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            var corners = BufferUtils.createShortBuffer(6).put(new short[]{-1, -1, 3, -1, -1, 3});
            backend.bufferData(GL15.GL_ARRAY_BUFFER, corners.flip(), GL15.GL_STATIC_DRAW);
            backend.vertexAttribPointer(0, 2, GL11.GL_SHORT, false, 2 * Short.BYTES, 0);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, storage);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 3L, GL15.GL_DYNAMIC_DRAW);
            int program = backend.createProgram();
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                layout(location=0) in vec2 position;
                layout(std430,binding=3) readonly buffer First { int a[]; };
                flat out uint count;
                void main() { gl_Position = vec4(position, 0, 1); count = uint(a.length()); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(std430,binding=3) readonly buffer Second { int b[]; };
                flat in uint count;
                layout(location=0) out uvec4 color;
                void main() { color = uvec4(count, b.length(), 2048, 10); }
                """);
            use(program);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            var pixel = BufferUtils.createIntBuffer(4);
            backend.readPixels(0, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT, pixel);
            int[] actual = new int[4];
            pixel.rewind().get(actual);
            assertArrayEquals(new int[]{0, 0, 1023, 3}, actual);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(storage);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void smallStoresRetainTheirLogicalSizeAndContents(int bytes) {
        int storage = backend.genBuffers();
        try {
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, storage);
            var input = BufferUtils.createByteBuffer(bytes);
            while (input.hasRemaining()) input.put((byte) input.remaining());
            backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, input.flip(), 0);
            assertEquals(input.remaining(), backend.getBoundBufferSize(GL_SHADER_STORAGE_BUFFER));
            var actual = BufferUtils.createByteBuffer(bytes);
            backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, actual);
            assertEquals(input, actual.rewind());
        } finally {
            backend.deleteBuffers(storage);
        }
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void runtimeArraysSeeOnlyTheAllocatedBytes(Source source) {
        int storage = backend.genBuffers();
        try {
            colorTarget();
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, storage);
            var data = BufferUtils.createByteBuffer(7 * Integer.BYTES + (source == Source.TAIL ? 3 : 0));
            data.asIntBuffer().put(new int[]{-1, 11, 12, 13, 14, 15, 16});
            data.position(Integer.BYTES);
            switch (source) {
                case MUTABLE_SIZE -> {
                    backend.bufferData(GL_SHADER_STORAGE_BUFFER, data.remaining(), GL15.GL_DYNAMIC_DRAW);
                    backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0, data);
                }
                case MUTABLE_DATA, TAIL -> backend.bufferData(GL_SHADER_STORAGE_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
                case IMMUTABLE_SIZE -> {
                    backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, data.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
                    backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0, data);
                }
                case IMMUTABLE_DATA -> backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, data, 0);
                case NAMED_SIZE -> {
                    backend.namedBufferData(storage, data.remaining(), GL15.GL_DYNAMIC_DRAW);
                    backend.namedBufferSubData(storage, 0, data);
                }
                case NAMED_DATA -> {
                    backend.bufferData(GL_SHADER_STORAGE_BUFFER, 64, GL15.GL_DYNAMIC_DRAW);
                    backend.namedBufferData(storage, data, GL15.GL_DYNAMIC_DRAW);
                }
                case INVALIDATE -> {
                    backend.bufferData(GL_SHADER_STORAGE_BUFFER, data.remaining(), GL15.GL_DYNAMIC_DRAW);
                    var mapping = backend.mapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, data.remaining(),
                        GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT);
                    assertNotNull(mapping);
                    mapping.put(data.duplicate());
                    assertTrue(backend.unmapBuffer(GL_SHADER_STORAGE_BUFFER));
                }
            }
            assertEquals(data.remaining(), backend.getBoundBufferSize(GL_SHADER_STORAGE_BUFFER));
            for (Stage stage : Stage.values()) {
                sampledProgram(stage, "layout(std430,binding=3) readonly buffer Values { int header; int items[]; };",
                    "vec4(float(header), float(items[0]), float(items[4]), float(items.length()))");
                assertSample(stage, 11, 12, 16, 5);
            }
        } finally {
            backend.deleteBuffers(storage);
        }
    }
}
