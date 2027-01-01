package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.lwjgl.opengl.GL43.GL_DISPATCH_INDIRECT_BUFFER;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeWorkgroupCountTest extends MipSamplingFixture {
    @Test
    void indirectCountsObserveOffsetZeroAndLaterBufferUpdates() {
        int commands = backend.genBuffers();
        int results = backend.genBuffers();
        try {
            backend.bindBuffer(GL_DISPATCH_INDIRECT_BUFFER, commands);
            backend.bufferData(GL_DISPATCH_INDIRECT_BUFFER, new int[]{1, 5, 2}, GL15.GL_DYNAMIC_DRAW);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, results);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 4L * Integer.BYTES, GL15.GL_DYNAMIC_READ);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, results);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 0) writeonly buffer Output { uvec2 result[]; };
                void main() {
                    if (all(equal(gl_GlobalInvocationID, uvec3(0))))
                        result[gl_NumWorkGroups.x - 1u] = gl_NumWorkGroups.yz;
                }
                """);
            use(program);
            backend.dispatchComputeIndirect(0);
            backend.bufferSubData(GL_DISPATCH_INDIRECT_BUFFER, 0, BufferUtils.createByteBuffer(12).putInt(2).putInt(3).putInt(4).flip());
            backend.dispatchComputeIndirect(0);
            assertResult(5, 2, 3, 4);
        } finally {
            backend.deleteBuffers(results);
            backend.deleteBuffers(commands);
        }
    }

    @Test
    void workgroupCountsFollowBatchedAndGpuWrittenIndirectDispatches() {
        int commands = backend.genBuffers();
        int results = backend.genBuffers();
        try {
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, commands);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, new int[]{11, 0, 0, 0}, GL15.GL_DYNAMIC_COPY);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, commands);
            int writer = backend.createProgram();
            attach(writer, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 1) writeonly buffer Command { uint words[]; };
                void main() {
                    words[1] = 4u;
                    words[2] = 3u;
                    words[3] = 2u;
                }
                """);
            use(writer);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            backend.bindBuffer(GL_DISPATCH_INDIRECT_BUFFER, commands);
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, results);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 9L * Integer.BYTES, GL15.GL_DYNAMIC_READ);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, results);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x = 2) in;
                layout(std430, binding = 1) readonly buffer Input { uint value; };
                layout(std430, binding = 2) writeonly buffer Output { uint result[]; };
                uniform uint adjustment;
                void main() {
                    if (any(notEqual(gl_GlobalInvocationID, uvec3(0)))) return;
                    uint i = (gl_NumWorkGroups.z - 1u) * 3u;
                    result[i] = gl_NumWorkGroups.x;
                    result[i+1u] = gl_NumWorkGroups.y;
                    result[i+2u] = gl_NumWorkGroups.z + value + adjustment;
                }
                """);
            use(program);
            backend.uniform1ui(backend.getUniformLocation(program, "adjustment"), 30);
            backend.beginComputeDispatchBatch();
            try {
                backend.dispatchCompute(2, 5, 1);
                backend.dispatchComputeIndirect(Integer.BYTES);
                backend.dispatchCompute(3, 1, 3);
            } finally {
                backend.endComputeDispatchBatch();
            }
            assertResult(2, 5, 42, 4, 3, 43, 3, 1, 44);
        } finally {
            backend.deleteBuffers(results);
            backend.deleteBuffers(commands);
        }
    }

    private void assertResult(int... expected) {
        var values = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, values);
        int[] actual = new int[expected.length];
        values.flip().asIntBuffer().get(actual);
        assertArrayEquals(expected, actual);
    }
}
