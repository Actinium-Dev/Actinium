package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class BufferContentsGLTest extends GLStateManagerIntegrationFixture {
    private static final int ARRAY = GL15.GL_ARRAY_BUFFER;
    private int buffer;

    @BeforeAll
    static void init() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("BufferContentsGLTest");
        GLStateManager.recreateDefaultVertexArray();
    }

    @BeforeEach
    void upload() {
        buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(ARRAY, buffer);
        GLSMBuffers.glBufferData(ARRAY, new int[] {1, 2, 3, 4}, GL15.GL_STATIC_DRAW);
    }

    @AfterEach
    void delete() {
        GLSMBuffers.glDeleteBuffers(buffer);
    }

    private void compareToDriver() {
        final int size = BackendManager.RENDER_BACKEND.getBufferParameteri(ARRAY, GL15.GL_BUFFER_SIZE);
        assertEquals(size, GLSMBuffers.glGetBufferParameteri(ARRAY, GL15.GL_BUFFER_SIZE));
        final ByteBuffer expected = BufferUtils.createByteBuffer(size);
        BackendManager.RENDER_BACKEND.getBufferSubData(ARRAY, 0, expected);
        final ByteBuffer actual = BufferUtils.createByteBuffer(size);
        assertTrue(BufferContents.read(buffer, 0, actual));
        assertEquals(expected, actual);
    }

    @Test
    void typedAndNamedUploadsMatchTheDriver() {
        compareToDriver();
        GLSMBuffers.glBufferSubData(ARRAY, 4, BufferUtils.createIntBuffer(3).put(new int[] {99, 51, 42}).flip().position(1));
        compareToDriver();
        assumeTrue(GL.getCapabilities().OpenGL45);
        GLSMBuffers.glNamedBufferData(buffer, new float[] {1, 2, 3, 4, 5}, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glNamedBufferSubData(buffer, 8, new float[] {0.5f, 1.5f});
        compareToDriver();
    }

    @Test
    void readMapsKeepTheCopyAndWriteMapsInvalidateIt() {
        GLSMBuffers.glMapBuffer(ARRAY, GL15.GL_READ_ONLY);
        GLSMBuffers.glGetBufferSubData(ARRAY, 0, BufferUtils.createByteBuffer(4));
        assertEquals(GL11.GL_INVALID_OPERATION, GL11.glGetError());
        assertTrue(GLSMBuffers.glUnmapBuffer(ARRAY));
        compareToDriver();
        GLSMBuffers.glMapBufferRange(ARRAY, 4, 4, GL30.GL_MAP_WRITE_BIT).putInt(0, 15);
        assertTrue(GLSMBuffers.glUnmapBuffer(ARRAY));
        assertFalse(BufferContents.isKnown(buffer));
        final ByteBuffer read = BufferUtils.createByteBuffer(4);
        GLSMBuffers.glGetBufferSubData(ARRAY, 4L, read);
        assertEquals(15, read.getInt(0));
    }

    @Test
    void indexedWritesAffectOnlyTheNewGenericBinding() {
        assumeTrue(GL.getCapabilities().OpenGL42);
        for (int target : new int[]{GL30.GL_TRANSFORM_FEEDBACK_BUFFER, GL42.GL_ATOMIC_COUNTER_BUFFER}) {
            final int other = GLSMBuffers.glGenBuffers();
            try {
                GLSMBuffers.glBindBuffer(target, other);
                GLSMBuffers.glBufferData(target, 32L, GL15.GL_DYNAMIC_DRAW);
                GLSMBuffers.glBindBuffer(target, buffer);
                GLSMBuffers.glBindBufferBase(target, 0, other);
                assertEquals(32, GLSMBuffers.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE));
                GLSMBuffers.glBufferSubData(target, 0, new int[]{9});
                compareToDriver();
                GLSMBuffers.glBindBuffer(target, buffer);
                GLSMBuffers.glBindBufferRange(target, 0, other, 0, 8);
                assertEquals(32, GLSMBuffers.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMBuffers.glBindBufferBase(target, 0, 0);
                GLSMBuffers.glDeleteBuffers(other);
            }
        }
    }

    @Test
    void copiesAndPixelWritesInvalidateTheDestination() {
        final int source = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, source);
            GLSMBuffers.glBufferData(GL31.GL_COPY_READ_BUFFER, new int[] {9, 8}, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, ARRAY, 0, 4, 8);
            assertFalse(BufferContents.isKnown(buffer));
        } finally {
            GLSMBuffers.glDeleteBuffers(source);
        }
        GLSMBuffers.glBufferData(ARRAY, new int[] {1, 2, 3, 4}, GL15.GL_STATIC_DRAW);
        compareToDriver();
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
        GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        assertFalse(BufferContents.isKnown(buffer));
    }

    @Test
    void shaderWritesPreventRecachingAfterAReplacementUpload() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
        assertFalse(BufferContents.isKnown(buffer));
        GLSMBuffers.glBufferData(ARRAY, new int[] {9, 8, 7}, GL15.GL_STATIC_DRAW);
        assertFalse(BufferContents.isKnown(buffer));
        assertEquals(3 * Integer.BYTES, BufferContents.size(buffer));
    }

    @Test
    void renderSystemUploadsAndClearsUseTheSameCopy() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        RenderSystem.bufferData(ARRAY, BufferUtils.createFloatBuffer(6), GL15.GL_DYNAMIC_DRAW);
        compareToDriver();
        RenderSystem.clearBufferSubData(ARRAY, GL30.GL_R32UI, 4, 4, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, new int[] {17});
        assertFalse(BufferContents.isKnown(buffer));
        final ByteBuffer read = BufferUtils.createByteBuffer(4);
        GLSMBuffers.glGetBufferSubData(ARRAY, 4L, read);
        assertEquals(17, read.getInt(0));
    }

    @Test
    void dynamicImmutableStorageAcceptsPartialWrites() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        GLSMBuffers.glBufferStorage(ARRAY, new int[] {9, 8, 7, 6, 5}, GL44.GL_DYNAMIC_STORAGE_BIT);
        GLSMBuffers.glBufferSubData(ARRAY, 8, new int[] {4, 3});
        compareToDriver();
    }
}
