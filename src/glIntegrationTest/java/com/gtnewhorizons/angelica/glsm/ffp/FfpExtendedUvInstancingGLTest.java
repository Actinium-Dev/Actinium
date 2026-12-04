package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FfpExtendedUvInstancingGLTest extends GLStateManagerIntegrationFixture {
    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("FfpExtendedUvInstancingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest
    @EnumSource(Instancing.class)
    void enabledInstanceArraysDoNotBecomeExtendedUvInputs(Instancing kind) {
        assumeTrue(!kind.usesVertexStorage() || GL.getCapabilities().OpenGL43);
        final int previousVao = GLSMVertexInput.getBoundVAO();
        final int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ROW0);
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ROW1);
            GLSMPrograms.setFfpInstancing(kind);
            final VertexKey key = VertexKey.fromState(true, true, true, false, 0b1101);
            final int program = feedbackProgram(key);
            try {
                if (kind == Instancing.NONE) {
                    assertEquals(5, GL20.glGetAttribLocation(program, "a_TexCoord2"));
                    assertEquals(6, GL20.glGetAttribLocation(program, "a_TexCoord3"));
                } else {
                    assertFalse(key.hasUnitVertexTexCoord(2));
                    assertFalse(key.hasUnitVertexTexCoord(3));
                    assertEquals(-1, GL20.glGetAttribLocation(program, "a_TexCoord2"));
                    assertEquals(-1, GL20.glGetAttribLocation(program, "a_TexCoord3"));
                    assertTrue(GL20.glGetUniformLocation(program, "u_CurrentTexCoord2") >= 0);
                    assertTrue(GL20.glGetUniformLocation(program, "u_CurrentTexCoord3") >= 0);
                }
            } finally {
                GL20.glDeleteProgram(program);
            }
        } finally {
            GLSMPrograms.setFfpInstancing(Instancing.NONE);
            GLSMVertexInput.glBindVertexArray(previousVao);
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"TEMPLATE", "CUBE", "SHADOW"})
    void extendedUnitsRetainTheirCurrentCoordinates(Instancing kind) {
        final int previousVao = GLSMVertexInput.getBoundVAO();
        final int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        final boolean previousDiscard = GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD);
        final Matrix4f matrix2 = new Matrix4f(GLStateManager.getTextures().getTextureUnitMatrix(2));
        final Matrix4f matrix3 = new Matrix4f(GLStateManager.getTextures().getTextureUnitMatrix(3));
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int output = GL15.glGenBuffers();
        int program = 0;
        try {
            GLSMMatrices.setTextureMatrix(2, new Matrix4f());
            GLSMMatrices.setTextureMatrix(3, new Matrix4f());
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ROW0);
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ROW1);
            GLSMPrograms.setFfpInstancing(kind);
            program = feedbackProgram(VertexKey.fromState(true, true, true, false, 0b1101));
            for (int location = 0; location < 16; location++) GL20.glDisableVertexAttribArray(location);
            GL20.glVertexAttrib4f(0, 0, 0, 0, 1);
            GL20.glVertexAttrib4f(1, 1, 1, 1, 1);
            GL20.glVertexAttrib4f(2, .25f, .5f, 0, 1);
            GL20.glVertexAttrib4f(4, 0, 0, 1, 0);
            GL20.glVertexAttrib4f(InstancedAttribs.LOC_ROW0, 1, 0, 0, 0);
            GL20.glVertexAttrib4f(InstancedAttribs.LOC_ROW1, 0, 1, 0, 0);
            GL20.glVertexAttrib4f(InstancedAttribs.LOC_ROW2, 0, 0, 1, 0);
            GL20.glVertexAttrib4f(InstancedAttribs.LOC_COLOR, 1, 1, 1, 1);
            GL20.glVertexAttrib4f(CubeInstancedAttribs.LOC_LIGHTMAP_SCALE, 0, 0, 1, 1);
            GL20.glVertexAttrib4f(CubeInstancedAttribs.LOC_CUBE_TEX, 0, 0, 1, 1);
            GL20.glUseProgram(program);
            final float[] unit2 = {.125f, .375f, .625f, 1};
            final float[] unit3 = {.25f, .5f, .75f, 1};
            GL20.glUniform4f(GL20.glGetUniformLocation(program, "u_CurrentTexCoord2"), unit2[0], unit2[1], unit2[2], unit2[3]);
            GL20.glUniform4f(GL20.glGetUniformLocation(program, "u_CurrentTexCoord3"), unit3[0], unit3[1], unit3[2], unit3[3]);
            GL15.glBindBuffer(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, output);
            GL15.glBufferData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 8L * Float.BYTES, GL15.GL_STREAM_READ);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, output);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBeginTransformFeedback(GL11.GL_POINTS);
            GL11.glDrawArrays(GL11.GL_POINTS, 0, 1);
            GL30.glEndTransformFeedback();
            final FloatBuffer result = BufferUtils.createFloatBuffer(8);
            GL15.glGetBufferSubData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, result);
            for (int component = 0; component < 4; component++) {
                assertEquals(unit2[component], result.get(component));
                assertEquals(unit3[component], result.get(component + 4));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (!previousDiscard) GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
            GL15.glDeleteBuffers(output);
            GL20.glUseProgram(previousProgram);
            if (program != 0) GL20.glDeleteProgram(program);
            GLSMPrograms.setFfpInstancing(Instancing.NONE);
            GLSMMatrices.setTextureMatrix(2, matrix2);
            GLSMMatrices.setTextureMatrix(3, matrix3);
            GLSMVertexInput.glBindVertexArray(previousVao);
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    @ParameterizedTest
    @EnumSource(Instancing.class)
    void unitZeroAliasesCompileForEveryInstanceLayout(Instancing kind) {
        assumeTrue(!kind.usesVertexStorage() || GL.getCapabilities().OpenGL43);
        GLSMPrograms.setFfpInstancing(kind);
        GLStateManager.ctx().unit23TexCoordSetDuringDraw = true;
        try {
            final VertexKey key = VertexKey.fromState(true, true, true, false, 0b1101);
            assertTrue(key.unit23UvFromUnit0());
            final int program = feedbackProgram(key);
            GL20.glDeleteProgram(program);
        } finally {
            GLSMPrograms.setFfpInstancing(Instancing.NONE);
        }
    }

    private static int feedbackProgram(VertexKey key) {
        final int shader = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        GL20.glShaderSource(shader, VertexShaderGenerator.generate(key));
        GL20.glCompileShader(shader);
        final int program = GL20.glCreateProgram();
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
            GL30.glTransformFeedbackVaryings(program, new CharSequence[] {"v_TexCoord2", "v_TexCoord3"}, GL30.GL_INTERLEAVED_ATTRIBS);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            return program;
        } catch (RuntimeException | Error failure) {
            GL20.glDeleteProgram(program);
            throw failure;
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}
