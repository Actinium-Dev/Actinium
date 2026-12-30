package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeGraphicsStorageReadTest extends MipSamplingFixture {
    private int storage(int target) {
        int buffer = backend.genBuffers();
        backend.bindBuffer(target, buffer);
        var data = BufferUtils.createByteBuffer(8 * Integer.BYTES);
        data.asIntBuffer().put(new int[]{1, 2, 3, 4, 5, 6, 7, 8});
        backend.bufferStorage(target, data.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
        backend.bufferSubData(target, 0, data);
        return buffer;
    }

    private void readProgram(Stage stage) {
        colorTarget();
        sampledProgram(stage, "layout(std430,binding=3) readonly buffer Data { int values[]; };",
            "vec4(float(values[0]),float(values[1]),float(values.length()),float(values[0]+values[1]))");
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, names = {"VERTEX", "FRAGMENT"})
    void readsOnlyTheCurrentRangeAndReturnsToBase(Stage stage) {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            readProgram(stage);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 16, 9);
            assertSample(stage, 5, 6, 2, 11);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 8, 15);
            assertSample(stage, 3, 4, 3, 7);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 16, Long.MAX_VALUE);
            assertSample(stage, 5, 6, 4, 11);
            assertEquals(buffer, backend.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 3));
            assertEquals(16, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, 3));
            assertEquals(Long.MAX_VALUE, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 3));
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, buffer);
            assertSample(stage, 1, 2, 8, 3);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void bothStagesSeeTheBytesAvailableAtEachDraw() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            colorTarget();
            int program = backend.createProgram();
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                layout(location=0) in vec2 position;
                layout(std430,binding=3) readonly buffer Data { int values[]; };
                flat out vec2 first;
                void main() {
                    gl_Position = vec4(position, 0, 1);
                    first = vec2(values[0], values.length());
                }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(std430,binding=3) readonly buffer Data { int values[]; };
                flat in vec2 first;
                layout(location=0) out vec4 color;
                void main() { color = vec4(first, values[1], values.length()); }
                """);
            use(program);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 16, 8);
            backend.viewport(0, 0, 1, 1);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            var replacement = BufferUtils.createIntBuffer(2).put(new int[]{50, 60}).flip();
            backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 16, replacement);
            backend.viewport(1, 0, 1, 1);
            backend.drawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 2);
            var colors = BufferUtils.createByteBuffer(8 * Float.BYTES);
            backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, colors);
            var actual = new float[8];
            colors.rewind().asFloatBuffer().get(actual);
            assertArrayEquals(new float[]{5, 2, 6, 2, 50, 2, 60, 2}, actual);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void scopedLoadsReadSignedAndUnsignedWordsFromTheBoundRanges(Stage stage) {
        int samples = storage(GL_SHADER_STORAGE_BUFFER);
        int indices = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            if (stage != Stage.COMPUTE) colorTarget();
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, samples);
            backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0,
                BufferUtils.createIntBuffer(2).put(new int[]{-7, 0x80000000}).flip());
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, samples, 0, 8);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, samples, 16, 8);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, indices);
            sampledProgram(stage, """
                #extension GL_KHR_memory_scope_semantics : require
                layout(std430,binding=3) readonly buffer Grid { int value; uint flags; } grid[2];
                layout(std430,binding=5) buffer Indices { uint entries[]; };
                vec4 loadValues() {
                    int n = atomicLoad(grid[0].value, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                    uint u = atomicLoad(grid[0].flags, gl_ScopeDevice, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
                    uint i = atomicLoad(entries[0], gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                    int m = atomicLoad(grid[i].value, gl_ScopeDevice, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
                    return vec4(n, u >> 31, i, m);
                }
                """, "loadValues()");
            assertSample(stage, -7, 1, 1, 5);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, samples, 24, 8);
            assertSample(stage, -7, 1, 1, 7);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(samples);
            backend.deleteBuffers(indices);
        }
    }

    @Test
    void aRangeCanReadTheCpuResidentStore() {
        int buffer = storage(GL31.GL_UNIFORM_BUFFER);
        try {
            readProgram(Stage.VERTEX);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 4, 12);
            assertSample(Stage.VERTEX, 2, 3, 3, 5);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void aRangeWithoutBackingBytesRejectsOnlyTheAffectedDraw() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            readProgram(Stage.FRAGMENT);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 16, 8);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 1L << 36, 8);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            var pixel = BufferUtils.createByteBuffer(4 * Float.BYTES);
            backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
            assertEquals(5f, pixel.getFloat(0));
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 8, 8);
            assertSample(Stage.FRAGMENT, 3, 4, 2, 7);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void unqualifiedBlocksSupplyVertexAndFragmentDataForImplicitLod() {
        images(GL30.GL_R32F);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, new float[]{.25f, .5f, .75f, 1f}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, buffer);
            int program = backend.createProgram();
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                layout(location=0) in vec2 position;
                layout(std430,binding=4) buffer Waves { vec2 offsets[]; };
                flat out vec2 origin;
                void main() {
                    gl_Position = vec4(position, 0, 1);
                    origin = offsets[0];
                }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(location=0) out vec4 color;
                layout(std430,binding=4) buffer Waves { vec2 offsets[]; };
                uniform sampler2D source;
                uniform float scale;
                flat in vec2 origin;
                void main() {
                    vec2 uv = gl_FragCoord.xy - offsets[1];
                    float wave = texture(source, uv * scale).r;
                    color = vec4(origin, offsets[1].x, wave);
                }
                """);
            use(program);
            backend.uniform1i(backend.getUniformLocation(program, "source"), 0);
            int scale = backend.getUniformLocation(program, "scale");
            backend.uniform1f(scale, .25f);
            assertSample(Stage.FRAGMENT, .25f, .5f, .75f, .125f);
            backend.uniform1f(scale, .5f);
            assertSample(Stage.FRAGMENT, .25f, .5f, .75f, .625f);
        } finally {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, 0);
            backend.deleteBuffers(buffer);
        }
    }
}
