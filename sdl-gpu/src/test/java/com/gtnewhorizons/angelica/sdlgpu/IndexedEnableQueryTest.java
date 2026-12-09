package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

class IndexedEnableQueryTest {
    @Test
    void diagnosticBindingReadsFollowBackendTargetsWithoutDriverQueries() {
        SDLGPURenderBackend backend = new SDLGPURenderBackend();
        int first = backend.genBuffers();
        int second = backend.genBuffers();
        int[] targets = {GL15.GL_ARRAY_BUFFER, GL15.GL_ELEMENT_ARRAY_BUFFER, GL31.GL_UNIFORM_BUFFER,
            GL21.GL_PIXEL_PACK_BUFFER, GL21.GL_PIXEL_UNPACK_BUFFER, GL31.GL_COPY_READ_BUFFER,
            GL31.GL_COPY_WRITE_BUFFER, GL40.GL_DRAW_INDIRECT_BUFFER, GL43.GL_DISPATCH_INDIRECT_BUFFER,
            GL43.GL_SHADER_STORAGE_BUFFER};
        for (int target : targets) backend.bindBuffer(target, first);
        for (int target : targets) {
            assertEquals(first, backend.getBoundBuffer(target));
            backend.bindBuffer(target, second);
            assertEquals(second, backend.getBoundBuffer(target));
            backend.bindBuffer(target, 0);
            assertEquals(0, backend.getBoundBuffer(target));
        }
        backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 1, first);
        assertEquals(first, backend.getBoundBuffer(GL31.GL_UNIFORM_BUFFER));
        backend.bindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 1, second, 32, 64);
        assertEquals(second, backend.getBoundBuffer(GL43.GL_SHADER_STORAGE_BUFFER));
    }

    @Test
    void rangeBindingRetainsGenericBufferAndFullWidthOffsets() {
        SDLGPURenderBackend backend = new SDLGPURenderBackend();
        int first = backend.genBuffers();
        int second = backend.genBuffers();
        long offset = 1L << 34;
        long size = (1L << 33) + 64;
        backend.bindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 9, first, offset, size);
        backend.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, second);
        assertEquals(second, backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
        assertEquals(first, backend.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, 9));
        assertEquals(offset, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, 9));
        assertEquals(size, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 9));
        backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 9, first);
        assertEquals(0, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, 9));
        assertEquals(0, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 9));
    }

    @Test
    void indexedBlendQueriesFollowIndependentDrawBufferChanges() {
        SDLGPURenderBackend backend = new SDLGPURenderBackend();
        backend.disable(GL11.GL_BLEND);
        backend.enablei(GL11.GL_BLEND, 1);
        assertFalse(backend.isEnabledIndexed(GL11.GL_BLEND, 0));
        assertTrue(backend.isEnabledIndexed(GL11.GL_BLEND, 1));
        backend.enable(GL11.GL_BLEND);
        backend.disablei(GL11.GL_BLEND, 1);
        assertTrue(backend.isEnabledIndexed(GL11.GL_BLEND, 0));
        assertFalse(backend.isEnabledIndexed(GL11.GL_BLEND, 1));
    }
}
