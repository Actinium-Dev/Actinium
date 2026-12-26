package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Indexed buffer bindings tracked by GLSM must answer every indexed query entry point, including the cases where the
 * driver holds a different name because a caller bound a buffer behind GLSM's back, and the cases where the queried
 * slot lies outside the tracked range and only the driver knows the answer.
 */
class GLSM_IndexedBufferQuery_GLTest extends GLStateManagerIntegrationFixture {

    private static final int BUFFER_SIZE = 16;

    @BeforeAll
    static void enableStateCaching() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("GLSM_IndexedBufferQuery_GLTest");
        assumeTrue(GL.getCapabilities().OpenGL31, "no uniform buffer objects on this context");
    }

    private static int makeBuffer(int target) {
        final int buffer = GLStateManager.glGenBuffers();
        GLStateManager.glBindBuffer(target, buffer);
        GLStateManager.glBufferData(target, BUFFER_SIZE, GL15.GL_DYNAMIC_DRAW);
        GLStateManager.glBindBuffer(target, 0);
        return buffer;
    }

    private record IndexedTarget(int target, int binding, int start, int size, int limit, int alignment) {}

    static Stream<IndexedTarget> indexedTargets() {
        return Stream.of(
            new IndexedTarget(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_UNIFORM_BUFFER_START,
                GL31.GL_UNIFORM_BUFFER_SIZE, GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT),
            new IndexedTarget(GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_SHADER_STORAGE_BUFFER_START,
                GL43.GL_SHADER_STORAGE_BUFFER_SIZE, GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS, GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT),
            new IndexedTarget(GL42.GL_ATOMIC_COUNTER_BUFFER, GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING, GL42.GL_ATOMIC_COUNTER_BUFFER_START,
                GL42.GL_ATOMIC_COUNTER_BUFFER_SIZE, GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS, 0),
            new IndexedTarget(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_START,
                GL30.GL_TRANSFORM_FEEDBACK_BUFFER_SIZE, GL30.GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS, 0));
    }

    @Test
    void unsupportedTargetsReportOneErrorWithoutQueryingTheDriver() {
        var caps = GL.getCapabilities();
        boolean storage = caps.OpenGL43 || caps.GL_ARB_shader_storage_buffer_object;
        boolean atomic = caps.OpenGL42 || caps.GL_ARB_shader_atomic_counters;
        assumeTrue(!storage || !atomic);
        if (!storage) assertUnsupportedBinding(GL43.GL_SHADER_STORAGE_BUFFER);
        if (!atomic) assertUnsupportedBinding(GL42.GL_ATOMIC_COUNTER_BUFFER);
    }

    private static void assertUnsupportedBinding(int target) {
        GLSMBuffers.glBindBufferBase(target, 0, 0);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    @ParameterizedTest
    @MethodSource("indexedTargets")
    void rangeQueriesPreserveBothBindingsOnErrorsAndClearOnDelete(IndexedTarget t) {
        if (t.target == GL43.GL_SHADER_STORAGE_BUFFER) assumeTrue(GL.getCapabilities().OpenGL43);
        if (t.target == GL42.GL_ATOMIC_COUNTER_BUFFER) assumeTrue(GL.getCapabilities().OpenGL42);
        int limit = GL11.glGetInteger(t.limit);
        int offset = t.alignment == 0 ? Integer.BYTES : GL11.glGetInteger(t.alignment);
        int buffer = GLSMBuffers.glGenBuffers();
        int other = makeBuffer(t.target);
        boolean bypass = GLStateManager.BYPASS_CACHE;
        try {
            GLSMBuffers.glBindBuffer(t.target, buffer);
            GLSMBuffers.glBufferData(t.target, offset + BUFFER_SIZE, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferRange(t.target, 0, buffer, offset, BUFFER_SIZE);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
            assertEquals(buffer, GLSMQueries.glGetInteger(t.binding));
            assertEquals(buffer, GL30.glGetIntegeri(t.binding, 0));
            GLSMBuffers.glBindBuffer(t.target, other);
            GLSMBuffers.glBindBufferBase(t.target, limit, buffer);
            assertRejected();
            GLSMBuffers.glBindBufferRange(t.target, 0, other, -offset, BUFFER_SIZE);
            assertRejected();
            GLSMBuffers.glBindBufferRange(t.target, 0, other, 0, 0);
            assertRejected();
            if (offset > 1) {
                GLSMBuffers.glBindBufferRange(t.target, 0, other, 1, BUFFER_SIZE);
                assertRejected();
            }
            if (t.target == GL30.GL_TRANSFORM_FEEDBACK_BUFFER) {
                GLSMBuffers.glBindBufferRange(t.target, 0, other, 0, BUFFER_SIZE - 1);
                assertRejected();
            }
            long[] output = {-1};
            GLSMQueries.glGetInteger64i_v(t.start, -1, output);
            assertRejected();
            assertEquals(-1, output[0]);
            assertEquals(other, GLSMQueries.glGetInteger(t.binding));
            assertIndexedBinding(t.target, t.binding, 0, buffer);
            assertEquals(offset, GLSMQueries.glGetIntegeri(t.start, 0));
            assertEquals(BUFFER_SIZE, GLSMQueries.glGetInteger64i(t.size, 0));
            GL30.glBindBufferBase(t.target, 0, other);
            GLSMQueries.glGetInteger64i_v(t.start, 0, output);
            assertEquals(offset, output[0]);
            assertEquals(BUFFER_SIZE, GLSMQueries.glGetFloati(t.size, 0));
            assertEquals(offset, GLSMQueries.glGetDoublei(t.start, 0));
            assertEquals(buffer, GLSMQueries.glGetInteger64i(t.binding, 0));
            GLStateManager.BYPASS_CACHE = true;
            assertEquals(other, GLSMBuffers.getIndexedBufferBinding(t.target, 0));
            GLStateManager.BYPASS_CACHE = false;
            GLSMBuffers.glBindBufferRange(t.target, 0, 0, -1, -1);
            assertEquals(0, GL30.glGetIntegeri(t.binding, 0));
            assertEquals(0, GLSMQueries.glGetInteger64i(t.size, 0));
            GLSMBuffers.glBindBufferRange(t.target, 0, buffer, offset, BUFFER_SIZE);
        } finally {
            GLStateManager.BYPASS_CACHE = bypass;
            GLSMBuffers.glDeleteBuffers(buffer);
            GLSMBuffers.glDeleteBuffers(other);
        }
        assertEquals(0, GLSMQueries.glGetInteger(t.binding));
        assertEquals(0, GLSMQueries.glGetIntegeri(t.binding, 0));
        assertEquals(0, GLSMQueries.glGetInteger64i(t.start, 0));
        assertEquals(0, GLSMQueries.glGetInteger64i(t.size, 0));
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    private static void assertRejected() {
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
    }

    @Test
    void arrayBufferHasNoIndexedBinding() {
        GLSMBuffers.glBindBufferBase(GL15.GL_ARRAY_BUFFER, 0, 0);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError());
    }

    private static void assertIndexedBinding(int target, int pname, int index, int expected) {
        assertEquals(expected, GLStateManager.glGetInteger(pname, index));
        assertEquals(expected, GLStateManager.glGetIntegeri(pname, index));

        final IntBuffer intParams = BufferUtils.createIntBuffer(1);
        GLStateManager.glGetIntegeri(pname, index, intParams);
        assertEquals(expected, intParams.get(0));
        GLStateManager.glGetIntegeri_v(pname, index, intParams);
        assertEquals(expected, intParams.get(0));

        final int[] arrayParams = new int[1];
        GLStateManager.glGetIntegeri_v(pname, index, arrayParams);
        assertEquals(expected, arrayParams[0]);

        assertEquals(expected != 0, GLStateManager.glGetBooleani(pname, index));
        final ByteBuffer boolParams = BufferUtils.createByteBuffer(1);
        GLStateManager.glGetBooleani_v(pname, index, boolParams);
        assertEquals(expected != 0 ? GL11.GL_TRUE : GL11.GL_FALSE, boolParams.get(0));

        assertEquals(expected, RenderSystem.getIndexedBufferBinding(target, index));
    }

    @Test
    void uniformBufferQueriesAnswerFromTrackedBinding() {
        final int index = 3;
        final int tracked = makeBuffer(GL31.GL_UNIFORM_BUFFER);
        final int bypassed = makeBuffer(GL31.GL_UNIFORM_BUFFER);
        try {
            GLStateManager.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, tracked);
            GL31.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, bypassed);
            assertEquals(bypassed, GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, index),
                "the bypassed binding must replace the tracked one on the driver");

            assertIndexedBinding(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, index, tracked);

            GL31.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, tracked);
        } finally {
            GLStateManager.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, 0);
            GLStateManager.glDeleteBuffers(bypassed);
            GLStateManager.glDeleteBuffers(tracked);
        }
    }

    @Test
    void shaderStorageBufferQueriesAnswerFromTrackedBinding() {
        assumeTrue(GL.getCapabilities().OpenGL43, "no shader storage buffer objects on this context");
        final int index = 5;
        final int tracked = makeBuffer(GL43.GL_SHADER_STORAGE_BUFFER);
        final int bypassed = makeBuffer(GL43.GL_SHADER_STORAGE_BUFFER);
        try {
            GLStateManager.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, tracked);
            GL43.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, bypassed);
            assertEquals(bypassed, GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, index),
                "the bypassed binding must replace the tracked one on the driver");

            assertIndexedBinding(GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING, index, tracked);

            GL43.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, tracked);
        } finally {
            GLStateManager.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, 0);
            GLStateManager.glDeleteBuffers(bypassed);
            GLStateManager.glDeleteBuffers(tracked);
        }
    }

    @Test
    void deletedBufferLeavesNoStaleIndexedBinding() {
        final int index = 7;
        final int buffer = makeBuffer(GL31.GL_UNIFORM_BUFFER);
        GLStateManager.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, buffer);
        assertIndexedBinding(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, index, buffer);

        GLStateManager.glDeleteBuffers(buffer);

        assertEquals(0, GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, index),
            "the driver drops bindings of a deleted buffer");
        assertIndexedBinding(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, index, 0);
    }

    @Test
    void renderSystemBindBufferBaseUpdatesTrackedBinding() {
        assumeTrue(GL.getCapabilities().OpenGL43, "no shader storage buffer objects on this context");
        final int index = 4;
        final int buffer = makeBuffer(GL43.GL_SHADER_STORAGE_BUFFER);
        try {
            RenderSystem.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, buffer);
            GL43.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, 0);
            assertEquals(0, GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, index),
                "the driver-only unbind applies");

            assertEquals(buffer, RenderSystem.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, index),
                "RenderSystem must record a successfully forwarded binding");
        } finally {
            GLStateManager.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, 0);
            GLStateManager.glDeleteBuffers(buffer);
        }
    }

    @Test
    void renderSystemDeleteBuffersDropsTrackedBinding() {
        assumeTrue(GL.getCapabilities().OpenGL43, "no shader storage buffer objects on this context");
        final int index = 4;
        final int buffer = makeBuffer(GL43.GL_SHADER_STORAGE_BUFFER);
        GLStateManager.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, buffer);

        RenderSystem.deleteBuffers(buffer);

        assertEquals(0, RenderSystem.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, index),
            "RenderSystem must invalidate the tracked name when deleting a buffer");
    }

    @Test
    void indexBeyondTrackedSlotsReadsTheDriver() {
        final int maxBindings = GL11.glGetInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS);
        assumeTrue(GLStateManager.INDEXED_BUFFER_SLOTS < maxBindings,
            "driver tracks no uniform buffer binding beyond the GLSM cache range");

        final int index = GLStateManager.INDEXED_BUFFER_SLOTS;
        final int tracked = makeBuffer(GL31.GL_UNIFORM_BUFFER);
        final int bypassed = makeBuffer(GL31.GL_UNIFORM_BUFFER);
        try {
            GLStateManager.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, tracked);
            assertIndexedBinding(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, index, tracked);

            GL31.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, bypassed);
            assertIndexedBinding(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, index, bypassed);
        } finally {
            GLStateManager.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, index, 0);
            GLStateManager.glDeleteBuffers(bypassed);
            GLStateManager.glDeleteBuffers(tracked);
        }
    }
}
