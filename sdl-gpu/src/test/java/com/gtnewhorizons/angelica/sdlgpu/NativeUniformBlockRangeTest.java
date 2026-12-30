package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class NativeUniformBlockRangeTest extends MipSamplingFixture {
    private static final String OCEAN = """
        layout(std140, binding=3) uniform PhysicsOcean { vec4 current; };
        layout(std140, binding=4) uniform PhysicsOceanChunk { vec4 offset; };
        uniform float gain;
        """;

    @ParameterizedTest
    @EnumSource(value = Stage.class, names = {"VERTEX", "FRAGMENT"})
    void missingOrShortBlockCannotReusePreviousDrawData(Stage stage) {
        colorTarget();
        int program = sampledProgram(stage, OCEAN, "current + offset * gain");
        int gain = backend.getUniformLocation(program, "gain");
        int buffer = bindOcean(GL31.GL_UNIFORM_BUFFER);
        try {
            backend.uniform1f(gain, 1);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.uniform1f(gain, 3);
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 4, 0);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 16, 4);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            var pixel = BufferUtils.createFloatBuffer(4);
            backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
            assertEquals(6, pixel.get(0));
            backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 16, 16);
            assertSample(stage, 16, 20, 24, 28);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void incompleteComputeBlockSkipsOnlyTheAffectedDispatchInABatch() {
        int program = sampledProgram(Stage.COMPUTE, OCEAN, "current + offset * gain");
        int gain = backend.getUniformLocation(program, "gain");
        int buffer = bindOcean(GL31.GL_UNIFORM_BUFFER);
        int result = backend.genBuffers();
        try {
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, 16L, GL15.GL_DYNAMIC_DRAW);
            backend.beginComputeDispatchBatch();
            try {
                backend.uniform1f(gain, 1);
                backend.dispatchCompute(1, 1, 1);
                backend.uniform1f(gain, 3);
                backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 4, 0);
                backend.dispatchCompute(1, 1, 1);
                backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 16, 4);
                backend.dispatchCompute(1, 1, 1);
            } finally {
                backend.endComputeDispatchBatch();
            }
            var bytes = BufferUtils.createByteBuffer(16);
            backend.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, bytes);
            assertEquals(6, bytes.getFloat(0));
            backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 16, 16);
            assertSample(Stage.COMPUTE, 16, 20, 24, 28);
        } finally {
            backend.deleteBuffers(result);
            backend.deleteBuffers(buffer);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void storageBufferWritesFeedBothUniformRanges(Stage stage) {
        checkStorageWrites(stage, false);
    }

    @Test
    void readOnlyMappingDoesNotHideSubsequentGpuWrites() {
        checkStorageWrites(Stage.FRAGMENT, true);
    }

    private void checkStorageWrites(Stage stage, boolean readOnly) {
        if (stage != Stage.COMPUTE) colorTarget();
        int flags = readOnly ? GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL30.GL_MAP_READ_BIT : 0;
        int buffer = bindOcean(GL43.GL_SHADER_STORAGE_BUFFER, flags);
        try {
            if (readOnly) assertNotNull(backend.mapBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 16, 16, flags));
            int writer = backend.createProgram();
            attach(writer, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=5) buffer Updates { vec4 displacement; vec4 delta; };
                void main() { delta += displacement; }
                """);
            use(writer);
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 5, buffer);
            int reader = sampledProgram(stage, OCEAN, "current + offset * gain");
            backend.uniform1f(backend.getUniformLocation(reader, "gain"), 1);
            for (int i = 1; i <= 2; i++) {
                backend.useProgram(writer);
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL42.GL_UNIFORM_BARRIER_BIT);
                backend.useProgram(reader);
                assertSample(stage, 6 + i, 8 + 2 * i, 10 + 3 * i, 12 + 4 * i);
            }
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void aPartialCoherentWriteOverlaysTheCorrectGpuRange() {
        colorTarget();
        int flags = GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL30.GL_MAP_WRITE_BIT;
        int buffer = bindOcean(GL43.GL_SHADER_STORAGE_BUFFER, flags);
        try {
            var mapped = backend.mapBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 20, 8, flags).asFloatBuffer();
            sampledProgram(Stage.FRAGMENT, OCEAN, "current + offset");
            mapped.put(0, 20).put(1, 30);
            assertSample(Stage.FRAGMENT, 6, 22, 33, 12);
            mapped.put(0, 40).put(1, 50);
            assertSample(Stage.FRAGMENT, 6, 42, 53, 12);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void blocksSharingOneGpuBindingCanUseDifferentLengths() {
        colorTarget();
        int buffer = bindOcean(GL43.GL_SHADER_STORAGE_BUFFER);
        try {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, buffer);
            sampledProgram(Stage.FRAGMENT, """
                layout(std140, binding=3) uniform First { vec4 base; };
                layout(std140, binding=3) uniform Second { vec4 before; vec4 after; };
                """, "base + 2 * after");
            assertSample(Stage.FRAGMENT, 11, 14, 17, 20);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    private int bindOcean(int target) {
        return bindOcean(target, 0);
    }

    private int bindOcean(int target, int flags) {
        int buffer = backend.genBuffers();
        backend.bindBuffer(target, buffer);
        var data = BufferUtils.createByteBuffer(32);
        data.asFloatBuffer().put(new float[]{1, 2, 3, 4, 5, 6, 7, 8});
        if (flags == 0) backend.bufferData(target, data, GL15.GL_DYNAMIC_DRAW);
        else backend.bufferStorage(target, data, flags);
        backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 3, buffer, 0, 16);
        backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 16, 16);
        return buffer;
    }
}
