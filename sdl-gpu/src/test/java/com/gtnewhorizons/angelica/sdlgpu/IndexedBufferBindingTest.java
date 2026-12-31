package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexedBufferBindingTest {
    enum Target {
        UNIFORM(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_UNIFORM_BUFFER_START,
            GL31.GL_UNIFORM_BUFFER_SIZE, GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT),
        STORAGE(GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_SHADER_STORAGE_BUFFER_START,
            GL43.GL_SHADER_STORAGE_BUFFER_SIZE, GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS, GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);

        final int target, binding, start, size, limit, alignment;

        Target(int target, int binding, int start, int size, int limit, int alignment) {
            this.target = target;
            this.binding = binding;
            this.start = start;
            this.size = size;
            this.limit = limit;
            this.alignment = alignment;
        }
    }

    private final SDLGPURenderBackend backend = new SDLGPURenderBackend();

    @ParameterizedTest
    @EnumSource(Target.class)
    void rejectedBindsKeepDistinctGenericAndIndexedBindings(Target t) {
        int first = backend.genBuffers();
        int second = backend.genBuffers();
        int other = backend.genBuffers();
        int alignment = backend.getInteger(t.alignment);
        int limit = backend.getInteger(t.limit);
        assertTrue(alignment > 0 && limit > 0);
        backend.bindBufferRange(t.target, 0, first, alignment, 3);
        backend.bindBuffer(t.target, second);
        for (int index : new int[]{-1, limit, Integer.MAX_VALUE}) {
            backend.bindBufferBase(t.target, index, other);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            assertEquals(second, backend.getBoundBuffer(t.target));
            backend.bindBufferRange(t.target, index, other, 0, 3);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            assertEquals(second, backend.getBoundBuffer(t.target));
            backend.getIndexedBufferBinding(t.target, index);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            for (int pname : new int[]{t.binding, t.start, t.size}) {
                backend.getIntegerIndexed(pname, index);
                assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
                backend.getInteger64Indexed(pname, index);
                assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            }
        }
        backend.bindBufferRange(t.target, 0, other, -alignment, 1);
        assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
        backend.bindBufferRange(t.target, 0, 0, -alignment, 0);
        assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
        if (alignment > 1) {
            backend.bindBufferRange(t.target, 0, other, alignment - 1, 2);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
        }
        for (long size : new long[]{0, -1, Long.MIN_VALUE}) {
            backend.bindBufferRange(t.target, 0, other, alignment, size);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
        }
        assertEquals(second, backend.getInteger(t.binding));
        assertEquals(first, backend.getIntegerIndexed(t.binding, 0));
        assertEquals(alignment, backend.getIntegerIndexed(t.start, 0));
        assertEquals(3, backend.getIntegerIndexed(t.size, 0));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @ParameterizedTest
    @EnumSource(Target.class)
    void fullWidthRangeCanPrecedeStorageAndResetsOnBaseAndUnbind(Target t) {
        int buffer = backend.genBuffers();
        int slot = backend.getInteger(t.limit) - 1;
        int alignment = backend.getInteger(t.alignment);
        assertTrue(alignment > 0 && slot >= 0);
        long offset = Long.MAX_VALUE - Long.MAX_VALUE % alignment;
        long size = (1L << 34) + 3;
        backend.bindBufferRange(t.target, slot, buffer, offset, size);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(buffer, backend.getInteger64Indexed(t.binding, slot));
        assertEquals(offset, backend.getInteger64Indexed(t.start, slot));
        assertEquals(size, backend.getInteger64Indexed(t.size, slot));
        assertEquals(Integer.MAX_VALUE, backend.getIntegerIndexed(t.start, slot));
        assertEquals(Integer.MAX_VALUE, backend.getIntegerIndexed(t.size, slot));
        assertEquals((double) size, backend.getDoubleIndexed(t.size, slot));
        backend.bindBufferBase(t.target, slot, buffer);
        assertEquals(buffer, backend.getIntegerIndexed(t.binding, slot));
        assertEquals(0, backend.getInteger64Indexed(t.start, slot));
        assertEquals(0, backend.getInteger64Indexed(t.size, slot));
        backend.bindBufferRange(t.target, slot, buffer, alignment, size);
        backend.bindBufferRange(t.target, slot, 0, alignment, -1);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(0, backend.getBoundBuffer(t.target));
        assertEquals(0, backend.getIndexedBufferBinding(t.target, slot));
        assertEquals(0, backend.getInteger64Indexed(t.start, slot));
        assertEquals(0, backend.getInteger64Indexed(t.size, slot));
    }

    @Test
    void nonIndexedTargetCannotChangeTheArrayBuffer() {
        int buffer = backend.genBuffers();
        backend.bindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        backend.bindBufferBase(GL15.GL_ARRAY_BUFFER, 0, 0);
        assertEquals(GL11.GL_INVALID_ENUM, backend.getError());
        backend.bindBufferRange(GL15.GL_ARRAY_BUFFER, 0, 0, 0, 0);
        assertEquals(GL11.GL_INVALID_ENUM, backend.getError());
        assertEquals(buffer, backend.getBoundBuffer(GL15.GL_ARRAY_BUFFER));
    }
}
