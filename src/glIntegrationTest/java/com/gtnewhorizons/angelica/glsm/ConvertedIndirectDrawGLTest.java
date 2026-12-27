package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL46;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ConvertedIndirectDrawGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void convertedQuadsPreserveIndirectDrawNumbersAndBindings(boolean indexed, boolean countBuffer) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ConvertedIndirectDrawGLTest");
        GLStateManager.bindDisplayContext(this, context);
        GLStateManager.recreateDefaultVertexArray();
        final int program = program();
        final int elements = GLSMBuffers.glGenBuffers();
        final int indirect = GLSMBuffers.glGenBuffers();
        final int parameter = countBuffer ? GLSMBuffers.glGenBuffers() : 0;
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, elements);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ints(0, 1, 2, 3), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, indirect);
            final IntBuffer commands = indexed
                ? ints(0, 1, 0, 0, 0, 4, 1, 0, 4, 0)
                : ints(0, 1, 0, 0, 4, 1, 4, 0);
            GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, commands, GL15.GL_STATIC_DRAW);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glClearColor(0, 0, 0, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);

            final long previousCalls = GLSMDraws.drawCalls;
            if (countBuffer) {
                GLSMBuffers.glBindBuffer(GL46.GL_PARAMETER_BUFFER, parameter);
                GLSMBuffers.glBufferData(GL46.GL_PARAMETER_BUFFER, ints(0, 2), GL15.GL_STATIC_DRAW);
                if (indexed) {
                    GLStateManager.glMultiDrawElementsIndirectCount(GL11.GL_QUADS, GL11.GL_UNSIGNED_INT, 0L, Integer.BYTES, 4, 0);
                } else {
                    GLStateManager.glMultiDrawArraysIndirectCount(GL11.GL_QUADS, 0L, Integer.BYTES, 4, 0);
                }
                assertEquals(parameter, GL11.glGetInteger(GL46.GL_PARAMETER_BUFFER_BINDING));
            } else if (indexed) {
                GLStateManager.glMultiDrawElementsIndirect(GL11.GL_QUADS, GL11.GL_UNSIGNED_INT, 0L, 2, 0);
            } else {
                GLStateManager.glMultiDrawArraysIndirect(GL11.GL_QUADS, 0L, 2, 0);
            }

            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(255, Byte.toUnsignedInt(pixel.get(0)));
            assertEquals(2, GLSMDraws.drawCalls - previousCalls);
            assertEquals(elements, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            assertEquals(indirect, GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMBuffers.glDeleteBuffers(elements);
            GLSMBuffers.glDeleteBuffers(indirect);
            if (countBuffer) GLSMBuffers.glDeleteBuffers(parameter);
        }
    }

    private static IntBuffer ints(int... values) {
        return BufferUtils.createIntBuffer(values.length).put(values).flip();
    }

    private static int program() {
        final int vertex = shader(GL20.GL_VERTEX_SHADER, """
            #version 460 core
            flat out int drawNumber;
            void main() {
                int i = gl_VertexID - 4;
                vec2 positions[4] = vec2[4](vec2(-1, -1), vec2(1, -1), vec2(1, 1), vec2(-1, 1));
                gl_Position = vec4(positions[i], 0, 1);
                drawNumber = gl_DrawID;
            }
            """);
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            flat in int drawNumber;
            out vec4 color;
            void main() { color = vec4(float(drawNumber), 0, 0, 1); }
            """);
        final int program = GL20.glCreateProgram();
        try {
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            return program;
        } finally {
            GL20.glDeleteShader(vertex);
            GL20.glDeleteShader(fragment);
        }
    }

    private static int shader(int stage, String source) {
        final int shader = GL20.glCreateShader(stage);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
        return shader;
    }
}
