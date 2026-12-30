package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.sdlgpu.IndexedBufferBindingTest.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeIndexedBufferBindingTest extends MipSamplingFixture {
    @ParameterizedTest
    @EnumSource(Target.class)
    void rejectedRangesNeverReachTheGlsmCache(Target t) {
        GLStateManager.markSplashComplete("NativeIndexedBufferBindingTest");
        int original = GLSMBuffers.glGenBuffers();
        int other = GLSMBuffers.glGenBuffers();
        int alignment = backend.getInteger(t.alignment);
        int limit = backend.getInteger(t.limit);
        assertTrue(alignment > 0 && limit > 0);
        try {
            GLSMBuffers.glBindBufferRange(t.target, 0, original, alignment, 7);
            GLSMBuffers.glBindBufferBase(t.target, limit, other);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
            GLSMBuffers.glBindBufferRange(t.target, 0, other, 0, 0);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
            assertEquals(original, GLSMQueries.glGetIntegeri(t.binding, 0));
            assertEquals(original, backend.getBoundBuffer(t.target));
            assertEquals(original, backend.getIndexedBufferBinding(t.target, 0));
            if (t == Target.STORAGE) {
                assertEquals(original, GLStateManager.ctx().boundStorageBuffer);
                assertEquals(alignment, GLStateManager.ctx().storageBufferOffsets[0]);
                assertEquals(7, GLStateManager.ctx().storageBufferSizes[0]);
            }
            for (int pname : new int[]{t.binding, t.start, t.size}) {
                int[] names = {original};
                GLSMQueries.glGetIntegeri_v(pname, limit, names);
                assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
                assertEquals(original, names[0]);
                var result = BufferUtils.createLongBuffer(2).put(0L).put(1, -2L);
                GLSMQueries.glGetInteger64i_v(pname, -1, result);
                assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
                assertEquals(-2L, result.get(1));
            }
            GLSMBuffers.glBindBufferRange(t.target, 0, 0, alignment, -1);
            assertEquals(0, GLSMBuffers.getIndexedBufferBinding(t.target, 0));
            assertEquals(0, backend.getBoundBuffer(t.target));
            if (t == Target.STORAGE) {
                assertEquals(0, GLStateManager.ctx().boundStorageBuffer);
                assertEquals(0, GLStateManager.ctx().storageBufferOffsets[0]);
                assertEquals(0, GLStateManager.ctx().storageBufferSizes[0]);
            }
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMBuffers.glDeleteBuffers(original);
            GLSMBuffers.glDeleteBuffers(other);
        }
    }

    @Test
    void lastStorageSlotCarriesComputeWritesIntoGraphicsStages() {
        int slot = backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) - 1;
        int target = GL43.GL_SHADER_STORAGE_BUFFER;
        int buffer = backend.genBuffers();
        try {
            colorTarget();
            backend.bindBufferBase(target, slot, buffer);
            backend.bufferData(target, new int[]{7}, GL15.GL_DYNAMIC_DRAW);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=%d) buffer Data { int total; };
                void main() { atomicAdd(total,5); }
                """.formatted(slot));
            use(program);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            for (Stage stage : new Stage[]{Stage.VERTEX, Stage.FRAGMENT}) {
                sampledProgram(stage, "layout(std430,binding=" + slot + ") readonly buffer Data { int total; };", "vec4(float(total))");
                assertSample(stage, 12, 12, 12, 12);
            }
        } finally {
            backend.bindBufferBase(target, slot, 0);
            backend.deleteBuffers(buffer);
        }
    }
}
