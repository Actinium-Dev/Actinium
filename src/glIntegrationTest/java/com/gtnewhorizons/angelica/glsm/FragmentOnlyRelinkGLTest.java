package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FragmentOnlyRelinkGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void generatedVertexStageMatchesStructArrayMembersAndInterfaceBlocks() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FragmentOnlyRelinkGLTest");
        ShaderManager.enable();
        int program = GLSMPrograms.glCreateProgram();
        int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            GLSMPrograms.glShaderSource(fragment, """
                #version 330 core
                struct Pair { vec2 a; float b[2]; };
                in Pair pair;
                in Block { vec3 tint; flat int id; } block;
                out vec4 color;
                void main() { color = vec4(pair.a, pair.b[1], 0.0) + vec4(block.tint, float(block.id)); }
                """);
            GLSMPrograms.glCompileShader(fragment);
            assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS),
                () -> GLSMPrograms.glGetShaderInfoLog(fragment));
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(fragment);
            ShaderManager.disable();
        }
    }

    @Test
    void fragmentInputsChangeOnlyAfterRecompilation() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FragmentOnlyRelinkGLTest");
        ShaderManager.enable();
        int program = GLSMPrograms.glCreateProgram();
        int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            GLSMPrograms.glShaderSource(fragment, """
                #version 330 core
                in vec4 actinium_FrontColor;
                out vec4 color;
                void main() { color = actinium_FrontColor; }
                """);
            GLSMPrograms.glCompileShader(fragment);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            assertTrue(GL20.glGetAttribLocation(program, "a_Color") >= 0);

            GLSMPrograms.glShaderSource(fragment, """
                #version 330 core
                in vec4 actinium_TexCoord0;
                out vec4 color;
                void main() { color = actinium_TexCoord0; }
                """);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            assertTrue(GL20.glGetAttribLocation(program, "a_Color") >= 0);

            GLSMPrograms.glCompileShader(fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            assertTrue(GL20.glGetAttribLocation(program, "a_TexCoord0") >= 0);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(fragment);
            ShaderManager.disable();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void aModCanSupplyItsOwnVertexStageAfterTheFirstLink() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FragmentOnlyRelinkGLTest");
        ShaderManager.enable();
        int program = GLSMPrograms.glCreateProgram();
        int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int vertex = GLSMPrograms.glCreateShader(GL20.GL_VERTEX_SHADER);
        try {
            GLSMPrograms.glShaderSource(fragment, """
                #version 330 core
                out vec4 color;
                void main() { color = vec4(1.0); }
                """);
            GLSMPrograms.glCompileShader(fragment);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            assertEquals(1, GLSMPrograms.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS));

            GLSMPrograms.glShaderSource(vertex, """
                #version 330 core
                in vec4 modPosition;
                void main() { gl_Position = modPosition; }
                """);
            GLSMPrograms.glCompileShader(vertex);
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            assertTrue(GL20.glGetAttribLocation(program, "modPosition") >= 0);
            assertEquals(2, GLSMPrograms.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS));
        } finally {
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
            ShaderManager.disable();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void failedRelinkRetainsTheCurrentExecutableUntilUnbound() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FragmentOnlyRelinkGLTest");
        ShaderManager.enable();
        int program = GLSMPrograms.glCreateProgram();
        int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int duplicate = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glUseProgram(program);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
            assertTrue(ShaderManager.getInstance().isActive());
            for (int shader : new int[]{fragment, duplicate}) {
                GLSMPrograms.glShaderSource(shader, """
                    #version 330 core
                    out vec4 color;
                    void main() { color = vec4(1.0); }
                    """);
                GLSMPrograms.glCompileShader(shader);
                assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetShaderi(shader, GL20.GL_COMPILE_STATUS));
            }
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glAttachShader(program, duplicate);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS));
            GLSMPrograms.glUseProgram(program);
            boolean bypass = GLStateManager.BYPASS_CACHE;
            try {
                GLStateManager.BYPASS_CACHE = true;
                GLSMPrograms.glUseProgram(program);
            } finally {
                GLStateManager.BYPASS_CACHE = bypass;
            }
            assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(program, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            GL11.glDrawArrays(GL11.GL_POINTS, 0, 1);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glUseProgram(program);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
            assertEquals(0, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            GLSMPrograms.glDetachShader(program, duplicate);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            GLSMPrograms.glUseProgram(program);
            assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(fragment);
            GLSMPrograms.glDeleteShader(duplicate);
            ShaderManager.disable();
        }
    }

    private static void assertLinked(int program) {
        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS),
            () -> GLSMPrograms.glGetProgramInfoLog(program));
    }
}
