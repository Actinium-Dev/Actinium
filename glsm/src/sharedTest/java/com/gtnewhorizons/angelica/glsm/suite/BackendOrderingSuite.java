package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Checks when queries, indexed draws and copies observe earlier commands. */
public interface BackendOrderingSuite {
    @Test
    default void samplesBecomeAvailableWithoutExplicitFlush() {
        RenderBackend gl = RENDER_BACKEND;
        assumeTrue(gl.supportsOcclusionQueries(), "The backend does not expose occlusion queries");
        try (var draw = new BackendDraw()) {
            draw.prepare(0);
            int query = gl.genQueries();
            try {
                gl.beginQuery(GL15.GL_SAMPLES_PASSED, query);
                try {
                    draw.draw(0xffffffff);
                } finally {
                    gl.endQuery(GL15.GL_SAMPLES_PASSED);
                }
                long start = System.nanoTime();
                while (gl.getQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) == GL11.GL_FALSE) {
                    assertTrue(System.nanoTime() - start < 5_000_000_000L, "Query still pending after 5 seconds");
                    Thread.yield();
                }
                assertEquals(2, gl.getQueryObjecti(query, GL15.GL_QUERY_RESULT));
                draw.assertPixels(0xffffffff, 0xffffffff);
            } finally {
                gl.deleteQueries(query);
            }
        }
    }

    @Test
    default void rewrittenIndicesMoveTheRestartBetweenDraws() {
        checkRestart((buffer, data) -> RENDER_BACKEND.bufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0,
            BufferUtils.createIntBuffer(data.length).put(data).flip()));
    }

    @Test
    default void mappedIndicesMoveTheRestartBetweenDraws() {
        checkRestart((buffer, data) -> writeMapped(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, data));
    }

    @Test
    default void computedIndicesMoveTheRestartBetweenDraws() {
        assumeTrue(!RENDER_BACKEND.isOpenGL() || GL.getCapabilities().OpenGL43);
        checkRestart((buffer, data) -> writeComputed(buffer, data, GL42.GL_ELEMENT_ARRAY_BARRIER_BIT));
    }

    private static void checkRestart(BiConsumer<Integer, int[]> update) {
        RenderBackend gl = RENDER_BACKEND;
        try (var draw = new BackendDraw()) {
            draw.prepare(0);
            int indices = gl.genBuffers();
            try {
                gl.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
                gl.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{0, 1, 2, 100, 0, 0, 0}, GL15.GL_DYNAMIC_DRAW);
                gl.primitiveRestartIndex(100);
                gl.enable(GL31.GL_PRIMITIVE_RESTART);
                gl.enable(GL11.GL_SCISSOR_TEST);
                gl.scissor(0, 0, 1, 1);
                draw.setTint(0xff0000ff);
                gl.drawElements(GL11.GL_TRIANGLES, 7, GL11.GL_UNSIGNED_INT, 0L);

                // Both a stale split at offset three and an unsplit draw produce only degenerate triangles.
                update.accept(indices, new int[]{0, 100, 0, 1, 2, 2, 2});
                gl.scissor(1, 0, 1, 1);
                draw.setTint(0x00ff00ff);
                gl.drawElements(GL11.GL_TRIANGLES, 7, GL11.GL_UNSIGNED_INT, 0L);
                draw.assertPixels(0xff0000ff, 0x00ff00ff);
            } finally {
                gl.disable(GL31.GL_PRIMITIVE_RESTART);
                gl.primitiveRestartIndex(0);
                gl.deleteBuffers(indices);
            }
        }
    }

    @Test
    default void copiesCaptureOnlyTheUpdatesBeforeThem() {
        checkCopies(source -> RENDER_BACKEND.bufferSubData(GL31.GL_COPY_READ_BUFFER, Integer.BYTES,
            BufferUtils.createIntBuffer(1).put(0, 44)));
    }

    @Test
    default void copiesCaptureMappedUpdatesAfterUnmap() {
        checkCopies(source -> writeMapped(GL31.GL_COPY_READ_BUFFER, Integer.BYTES, new int[]{44}));
    }

    @Test
    default void copiesCaptureComputeWritesAfterTheBufferBarrier() {
        assumeTrue(!RENDER_BACKEND.isOpenGL() || GL.getCapabilities().OpenGL43);
        checkCopies(source -> writeComputed(source, new int[]{11, 44, 33}, GL42.GL_BUFFER_UPDATE_BARRIER_BIT));
    }

    private static void checkCopies(IntConsumer update) {
        RenderBackend gl = RENDER_BACKEND;
        int source = gl.genBuffers();
        int copies = gl.genBuffers();
        try {
            int read = GL31.GL_COPY_READ_BUFFER;
            int write = GL31.GL_COPY_WRITE_BUFFER;
            gl.bindBuffer(read, source);
            gl.bufferData(read, new int[]{11, 22, 33}, GL15.GL_DYNAMIC_DRAW);
            gl.bindBuffer(write, copies);
            int size = 3 * Integer.BYTES;
            gl.bufferData(write, 2L * size, GL15.GL_STATIC_DRAW);
            gl.copyBufferSubData(read, write, 0, 0, size);
            update.accept(source);
            gl.copyBufferSubData(read, write, 0, size, size);
            gl.bufferData(read, new int[]{55, 66, 77}, GL15.GL_DYNAMIC_DRAW);

            var actual = BufferUtils.createIntBuffer(6);
            gl.getBufferSubData(write, 0, actual);
            int[] snapshots = new int[6];
            actual.get(0, snapshots);
            assertArrayEquals(new int[]{11, 22, 33, 11, 44, 33}, snapshots);
            var current = BufferUtils.createIntBuffer(3);
            gl.getBufferSubData(read, 0, current);
            int[] contents = new int[3];
            current.get(0, contents);
            assertArrayEquals(new int[]{55, 66, 77}, contents);
            assertEquals(GL11.GL_NO_ERROR, gl.getError());
        } finally {
            gl.deleteBuffers(copies);
            gl.deleteBuffers(source);
        }
    }

    private static void writeMapped(int target, int offset, int[] data) {
        RenderBackend gl = RENDER_BACKEND;
        int length = data.length * Integer.BYTES;
        var mapped = gl.mapBufferRange(target, offset, length, GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(mapped);
        try {
            assertEquals(length, mapped.capacity());
            mapped.asIntBuffer().put(data);
            gl.flushMappedBufferRange(target, 0, length);
        } finally {
            assertTrue(gl.unmapBuffer(target));
        }
    }

    @Test
    default void indirectDispatchReadsGpuWrittenGroupCountsAtByteOffset() {
        RenderBackend gl = RENDER_BACKEND;
        assumeTrue(!gl.isOpenGL() || GL.getCapabilities().OpenGL43);
        int commands = gl.genBuffers();
        int output = gl.genBuffers();
        int target = GL43.GL_DISPATCH_INDIRECT_BUFFER;
        try {
            gl.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
            gl.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, new int[5], GL15.GL_DYNAMIC_DRAW);
            gl.bindBuffer(target, commands);
            gl.bufferData(target, new int[]{1, 1, 1, 1, 1, 1}, GL15.GL_DYNAMIC_DRAW);
            writeComputed(commands, new int[]{2, 1, 1, 4, 1, 1}, GL43.GL_COMMAND_BARRIER_BIT);
            dispatchCopy(output, new int[]{11, 22, 33, 44, 55}, GL42.GL_BUFFER_UPDATE_BARRIER_BIT,
                () -> gl.dispatchComputeIndirect(3L * Integer.BYTES));

            gl.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
            var actual = BufferUtils.createIntBuffer(5);
            gl.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
            int[] words = new int[5];
            actual.get(words);
            assertArrayEquals(new int[]{11, 22, 33, 44, 0}, words);
            assertEquals(GL11.GL_NO_ERROR, gl.getError());
        } finally {
            gl.bindBuffer(target, 0);
            gl.deleteBuffers(output);
            gl.deleteBuffers(commands);
        }
    }

    private static void writeComputed(int buffer, int[] data, int barrier) {
        dispatchCopy(buffer, data, barrier, () -> RENDER_BACKEND.dispatchCompute(data.length, 1, 1));
    }

    private static void dispatchCopy(int buffer, int[] data, int barrier, Runnable dispatch) {
        RenderBackend gl = RENDER_BACKEND;
        int previous = gl.getInteger(GL20.GL_CURRENT_PROGRAM);
        int program = gl.createProgram();
        int shader = gl.createShader(GL43.GL_COMPUTE_SHADER);
        int input = gl.genBuffers();
        int storage = GL43.GL_SHADER_STORAGE_BUFFER;
        try {
            gl.shaderSource(shader, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 0) readonly buffer Source { uint src[]; };
                layout(std430, binding = 1) buffer Destination { uint dst[]; };
                void main() {
                    uint i = gl_GlobalInvocationID.x;
                    dst[i] = src[i];
                }
                """);
            gl.compileShader(shader);
            assertEquals(GL11.GL_TRUE, gl.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> gl.getShaderInfoLog(shader, 4096));
            gl.attachShader(program, shader);
            gl.linkProgram(program);
            assertEquals(GL11.GL_TRUE, gl.getProgrami(program, GL20.GL_LINK_STATUS), () -> gl.getProgramInfoLog(program, 4096));
            gl.bindBuffer(storage, input);
            gl.bufferData(storage, data, GL15.GL_STATIC_DRAW);
            gl.bindBufferBase(storage, 0, input);
            gl.bindBufferBase(storage, 1, buffer);
            gl.useProgram(program);
            dispatch.run();
            gl.memoryBarrier(barrier);
        } finally {
            gl.useProgram(previous);
            gl.bindBufferBase(storage, 0, 0);
            gl.bindBufferBase(storage, 1, 0);
            gl.deleteBuffers(input);
            gl.deleteShader(shader);
            gl.deleteProgram(program);
        }
    }
}
