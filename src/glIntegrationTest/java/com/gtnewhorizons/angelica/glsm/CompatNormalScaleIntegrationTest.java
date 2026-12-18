package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercise a legacy program whose only active compatibility uniform is the scale. */
class CompatNormalScaleIntegrationTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(strings = {
        "#version 120\nvoid main() { gl_Position = vec4(gl_NormalScale, 0.0, 0.0, 1.0); }",
        "#version 120\n#define SCALE gl_NormalScale\nvoid main() { gl_Position = vec4(SCALE); }",
        "#version 120\n#define SCALE(x) ((x) * gl_NormalScale)\nvoid main() { gl_Position = vec4(SCALE(gl_NormalScale)); }",
        """
        #version 120
        #define USE_SCALE (1)
        #define SCALE(value) \\
            ((value) * gl_NormalScale)
        #ifdef USE_SCALE
        #if defined(SCALE) && USE_SCALE
        void main() { gl_Position = vec4(SCALE(1.0)); }
        #else
        void main() { gl_Position = vec4(0.0); }
        #endif
        #else
        void main() { gl_Position = vec4(-1.0); }
        #endif
        """,
        """
        #version 120
        #define SCALE(x) ((x) * gl_NormalScale)
        #ifndef SCALE
        void main() { gl_Position = vec4(0.0); }
        #else
        void main() { gl_Position = vec4(SCALE(1.0)); }
        #endif
        """
    })
    void linkedProgramReceivesScaleWhenTheNormalMatrixIsOptimizedOut(String source) {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        final int previousMode = GLSMMatrices.getMatrixMode().getMode();
        final int previousProgram = GLSMPrograms.getActiveProgram();
        final int shader = GLSMPrograms.glCreateShader(GL20.GL_VERTEX_SHADER);
        final int program = GLSMPrograms.glCreateProgram();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        try {
            GL20.glShaderSource(shader, CompatShaderTransformer.transform(source, false));
            GLSMPrograms.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            GLSMPrograms.glAttachShader(program, shader);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            final int location = GL20.glGetUniformLocation(program, "actinium_NormalScale");
            assertTrue(location >= 0);
            assertEquals(-1, GL20.glGetUniformLocation(program, "actinium_NormalMatrix"));

            for (float z : new float[] {8, 2, 0}) {
                GLSMMatrices.glLoadIdentity();
                GLSMMatrices.glRotatef(37, 0, 1, 0);
                GLSMMatrices.glScalef(4, 2, z);
                GLSMPrograms.glUseProgram(program);
                assertEquals(z == 0 ? 1 : z, GL20.glGetUniformf(program, location), 1.0e-5f);
                GLSMPrograms.glUseProgram(0);
            }
        } finally {
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(previousMode);
            GLSMPrograms.glUseProgram(previousProgram);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(shader);
        }
    }
}
