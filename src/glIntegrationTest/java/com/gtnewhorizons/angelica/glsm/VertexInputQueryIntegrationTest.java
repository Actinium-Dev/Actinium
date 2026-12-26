package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class VertexInputQueryIntegrationTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void enableStateCaching() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("VertexInputQueryIntegrationTest");
    }

    @Test
    void sharedBindingQueriesFollowTheVaoAndRetainTheFullOffset() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        final int firstVao = GLSMVertexInput.glGenVertexArrays();
        final int secondVao = GLSMVertexInput.glGenVertexArrays();
        final int buffer = GLSMBuffers.glGenBuffers();
        final int binding = 3;
        final int position = 1;
        final int material = 2;
        try {
            GLSMVertexInput.glBindVertexArray(firstVao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, 128, GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glBindVertexBuffer(binding, buffer, 16, 32);
            GLSMVertexInput.glVertexAttribFormat(position, 3, GL11.GL_FLOAT, false, 4);
            GLSMVertexInput.glVertexAttribIFormat(material, 1, GL11.GL_UNSIGNED_INT, 20);
            GLSMVertexInput.glVertexAttribBinding(position, binding);
            GLSMVertexInput.glVertexAttribBinding(material, binding);
            GLSMVertexInput.glVertexBindingDivisor(binding, 2);

            assertEquals(GL32.glGetInteger64i(GL43.GL_VERTEX_BINDING_OFFSET, binding), GLSMQueries.glGetInteger64i(GL43.GL_VERTEX_BINDING_OFFSET, binding));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            // Some drivers truncate offsets beyond the buffer. Check the full cached value independently.
            final long offset = (1L << 54) + 3;
            GLSMVertexInput.glBindVertexBuffer(binding, buffer, offset, 32);
            final LongBuffer values = BufferUtils.createLongBuffer(2);
            values.position(1);
            GLSMQueries.glGetInteger64i_v(GL43.GL_VERTEX_BINDING_OFFSET, binding, values);
            assertEquals(offset, values.get(1));
            assertEquals(1, values.position());
            assertEquals(GL20.glGetVertexAttribi(position, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET),
                GLSMQueries.glGetVertexAttribi(position, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET));
            assertEquals(buffer, GLSMQueries.glGetVertexAttribi(material, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING));
            assertEquals(2, GLSMQueries.glGetVertexAttribi(position, GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR));

            GLSMVertexInput.glBindVertexArray(secondVao);
            assertEquals(0, GLSMQueries.glGetIntegeri(GLSMQueries.GL_VERTEX_BINDING_BUFFER, binding));
            GLSMVertexInput.glBindVertexArray(firstVao);
            assertEquals(buffer, GLSMQueries.glGetIntegeri(GLSMQueries.GL_VERTEX_BINDING_BUFFER, binding));

            GLSMVertexInput.glVertexAttribPointer(position, 3, GL11.GL_FLOAT, false, 0, 8L);
            assertEquals(position, GLSMQueries.glGetVertexAttribi(position, GL43.GL_VERTEX_ATTRIB_BINDING));
            assertEquals(12, GLSMQueries.glGetIntegeri(GL43.GL_VERTEX_BINDING_STRIDE, position));
            assertEquals(8L, GLSMQueries.glGetVertexAttribPointer(position, GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER));
            assertEquals(offset, GLSMQueries.glGetInteger64i(GL43.GL_VERTEX_BINDING_OFFSET, binding));
        } finally {
            GLSMVertexInput.glDeleteVertexArrays(secondVao);
            GLSMVertexInput.glDeleteVertexArrays(firstVao);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void currentAttributeQueriesPreserveSignedAndUnsignedLanesAcrossListReplay() {
        assumeTrue(GL.getCapabilities().OpenGL30);
        final int index = 7;
        final int pname = GL20.GL_CURRENT_VERTEX_ATTRIB;
        final int list = GLSMDraws.glGenLists(1);
        final IntBuffer values = BufferUtils.createIntBuffer(5);
        final IntBuffer nativeValues = BufferUtils.createIntBuffer(4);
        values.position(1);
        try {
            GLSMCurrentAttribs.glVertexAttribI4i(index, Integer.MIN_VALUE, -9, 20_000_001, 12);
            GLSMDraws.glNewList(list, GL11.GL_COMPILE);
            GLSMCurrentAttribs.glVertexAttribI4ui(index, -1, Integer.MIN_VALUE, 20_000_001, 7);
            GLSMDraws.glEndList();

            GLSMQueries.glGetVertexAttribIiv(index, pname, values);
            GL30.glGetVertexAttribIiv(index, pname, nativeValues);
            for (int i = 0; i < 4; i++) assertEquals(nativeValues.get(i), values.get(i + 1));
            assertEquals(Integer.MIN_VALUE, values.get(1));
            assertEquals(1, values.position());

            GLSMDraws.glCallList(list);
            final int[] unsigned = new int[4];
            GLSMQueries.glGetVertexAttribIuiv(index, pname, unsigned);
            assertArrayEquals(new int[]{-1, Integer.MIN_VALUE, 20_000_001, 7}, unsigned);

            values.put(1, 12345);
            GLSMQueries.glGetVertexAttribIiv(index, GL11.GL_TEXTURE_2D, values);
            assertEquals(12345, values.get(1));
            assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError());
        } finally {
            GLSMCurrentAttribs.glVertexAttrib4f(index, 0, 0, 0, 1);
            GLSMDraws.glDeleteLists(list, 1);
        }
    }
}
