package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VertexArrayBindingGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("VertexArrayBindingGLTest");
    }

    @BeforeEach
    void initializeDefaultArray() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @Test
    void duplicateBindsKeepNativeElementBindingsAndDeleteRestoresTheDefaultArray() {
        final int first = GLSMVertexInput.glGenVertexArrays();
        final int second = GLSMVertexInput.glGenVertexArrays();
        final int firstElement = GLSMBuffers.glGenBuffers();
        final int secondElement = GLSMBuffers.glGenBuffers();
        try {
            GLSMVertexInput.glBindVertexArray(first);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, firstElement);
            GLSMVertexInput.glBindVertexArray(second);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, secondElement);
            GLSMVertexInput.glBindVertexArray(first);
            GLSMVertexInput.glBindVertexArray(first);
            assertNativeBindings(first, firstElement);
            assertEquals(firstElement, GLStateManager.ctx().vaos.boundEBO);
            GLSMVertexInput.glBindVertexArray(second);
            GLSMVertexInput.glBindVertexArray(second);
            assertNativeBindings(second, secondElement);
            assertEquals(secondElement, GLStateManager.ctx().vaos.boundEBO);
            GLSMVertexInput.glDeleteVertexArrays(second);
            assertFalse(GL30.glIsVertexArray(second));
            GLSMVertexInput.glBindVertexArray(0);
            assertNativeBindings(GLStateManager.getDefaultVAO(), 0);
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(first);
            GLSMVertexInput.glDeleteVertexArrays(second);
            GLSMBuffers.glDeleteBuffers(firstElement);
            GLSMBuffers.glDeleteBuffers(secondElement);
        }
    }

    @Test
    void failedStateFlushRestoresTheElementBufferOnTheSameArray() {
        final Runnable previousFlush = BatchStateGuard.flush;
        final int array = GLSMVertexInput.glGenVertexArrays();
        final int indices = GLSMBuffers.glGenBuffers();
        final IllegalStateException failure = new IllegalStateException("Batch upload failed");
        try {
            GLSMVertexInput.glBindVertexArray(array);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            BatchStateGuard.flush = () -> {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
                throw failure;
            };

            assertSame(failure, assertThrows(IllegalStateException.class, BatchStateGuard::beforeChange));
            assertFalse(BatchStateGuard.isSuspended());
            assertNativeBindings(array, indices);
            assertEquals(indices, GLSMVertexInput.getBoundEBO());
        } finally {
            BatchStateGuard.flush = previousFlush;
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(array);
            GLSMBuffers.glDeleteBuffers(indices);
        }
    }

    @Test
    void cacheBypassRebindsTheNativeArrayEvenWhenTheLogicalNameMatches() {
        final int expected = GLSMVertexInput.glGenVertexArrays();
        final int other = GLSMVertexInput.glGenVertexArrays();
        final boolean oldBypass = GLStateManager.BYPASS_CACHE;
        try {
            GLSMVertexInput.glBindVertexArray(expected);
            GL30.glBindVertexArray(other);
            GLStateManager.BYPASS_CACHE = true;
            GLSMVertexInput.glBindVertexArray(expected);
            assertNativeBindings(expected, 0);
        } finally {
            GLStateManager.BYPASS_CACHE = oldBypass;
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(expected);
            GLSMVertexInput.glDeleteVertexArrays(other);
        }
    }

    @Test
    void duplicateBindIsStillRecordedForDisplayListReplay() {
        final int recorded = GLSMVertexInput.glGenVertexArrays();
        final int other = GLSMVertexInput.glGenVertexArrays();
        final int list = GLSMDraws.glGenLists(1);
        try {
            GLSMVertexInput.glBindVertexArray(recorded);
            GLSMDraws.glNewList(list, GL11.GL_COMPILE);
            GLSMVertexInput.glBindVertexArray(recorded);
            GLSMDraws.glEndList();
            GLSMVertexInput.glBindVertexArray(other);
            GLSMDraws.glCallList(list);
            assertNativeBindings(recorded, 0);
        } finally {
            if (DisplayListManager.isRecording()) GLSMDraws.glEndList();
            GLSMDraws.glDeleteLists(list, 1);
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(recorded);
            GLSMVertexInput.glDeleteVertexArrays(other);
        }
    }

    private static void assertNativeBindings(int array, int elementBuffer) {
        assertEquals(array, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
        assertEquals(elementBuffer, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }
}
