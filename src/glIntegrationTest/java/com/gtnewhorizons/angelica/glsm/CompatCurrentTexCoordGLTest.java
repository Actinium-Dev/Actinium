package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.joml.Vector4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatCurrentTexCoordGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void createGlContext() {
        GLStateManagerIntegrationFixture.createGlContext(true);
    }

    @Test
    void linkedModShaderReceivesCurrentCoordinatesOnBindAndDrawAfterRelink() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        final boolean wasEnabled = ShaderManager.isEnabled();
        final int previousProgram = GLSMPrograms.getActiveProgram();
        final var oldUnit2 = new Vector4f(ShaderManager.getCurrentTexCoord(2));
        final var oldUnit3 = new Vector4f(ShaderManager.getCurrentTexCoord(3));
        final int program = GLSMPrograms.glCreateProgram();
        final int otherProgram = GLSMPrograms.glCreateProgram();
        final int vertex = GLSMPrograms.glCreateShader(GL20.GL_VERTEX_SHADER);
        final int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            if (!wasEnabled) ShaderManager.enable();
            compile(vertex, """
                #version 120
                varying vec4 tc;
                void main() {
                    tc = gl_MultiTexCoord2 + gl_MultiTexCoord3 + gl_MultiTexCoord4 + gl_MultiTexCoord7;
                    gl_Position = vec4(tc.xy, 0.0, 1.0);
                }
                """);
            compile(fragment, """
                #version 120
                varying vec4 tc;
                void main() { gl_FragColor = tc / 4.0; }
                """);
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glAttachShader(program, fragment);
            link(program);
            GLSMPrograms.glAttachShader(otherProgram, vertex);
            GLSMPrograms.glAttachShader(otherProgram, fragment);
            link(otherProgram);

            setCoords(0.25f, 0.5f);
            GLSMPrograms.glUseProgram(program);
            assertCoords(program, 0.25f, 0.5f);

            setCoords(0.75f, 0.125f);
            ShaderManager.getInstance().preDraw();
            assertCoords(program, 0.75f, 0.125f);

            setCoords(0.375f, 0.625f);
            GLSMPrograms.glUseProgram(otherProgram);
            assertCoords(otherProgram, 0.375f, 0.625f);
            GLSMPrograms.glUseProgram(program);
            assertCoords(program, 0.375f, 0.625f);

            link(program);
            ShaderManager.getInstance().preDraw();
            assertCoords(program, 0.375f, 0.625f);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            ShaderManager.setCurrentTexCoord(2, oldUnit2.x, oldUnit2.y, oldUnit2.z, oldUnit2.w);
            ShaderManager.setCurrentTexCoord(3, oldUnit3.x, oldUnit3.y, oldUnit3.z, oldUnit3.w);
            if (!wasEnabled) ShaderManager.disable();
            GLSMPrograms.glUseProgram(previousProgram);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteProgram(otherProgram);
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    private static void compile(int shader, String source) {
        GLSMPrograms.glShaderSource(shader, source);
        GLSMPrograms.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
    }

    private static void link(int program) {
        GLSMPrograms.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
    }

    private static void setCoords(float first, float second) {
        GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE2, first, second);
        GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE3, second, first);
    }

    private static void assertCoords(int program, float first, float second) {
        final var values = BufferUtils.createFloatBuffer(4);
        for (int unit = 2; unit <= 3; unit++) {
            final int location = GL20.glGetUniformLocation(program, "actinium_CurrentTexCoord" + unit);
            assertTrue(location >= 0, "current coordinate for unit " + unit);
            GL20.glGetUniformfv(program, location, values);
            assertArrayEquals(new float[] {first, second, 0.0f, 1.0f},
                new float[] {values.get(0), values.get(1), values.get(2), values.get(3)}, 0.0f);
            float temporary = first;
            first = second;
            second = temporary;
        }
    }
}
