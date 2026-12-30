package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        int buffer = bindOcean();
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
        int buffer = bindOcean();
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

    private int bindOcean() {
        int target = GL31.GL_UNIFORM_BUFFER;
        int buffer = backend.genBuffers();
        backend.bindBuffer(target, buffer);
        backend.bufferData(target, new float[]{1, 2, 3, 4, 5, 6, 7, 8}, GL15.GL_DYNAMIC_DRAW);
        backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 3, buffer, 0, 16);
        backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 16, 16);
        return buffer;
    }
}
