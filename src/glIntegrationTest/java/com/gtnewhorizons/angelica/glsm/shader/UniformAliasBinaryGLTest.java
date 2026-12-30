package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UniformAliasBinaryGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(strings = {"sample", "actinium_renamed_sample"})
    void cachedProgramsRecoverOnlyNamesRewrittenByTheCompiler(String identifier, @TempDir Path root) {
        assumeTrue(GL.getCapabilities().OpenGL41 && GL11.glGetInteger(GL41.GL_NUM_PROGRAM_BINARY_FORMATS) > 0);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        ShaderDiskCache.configure(root, "reserved-uniforms");
        ProgramBinaryCache.useDriverIdForTesting("test");
        ProgramBinaryCache.usePackForPrecompile("test");
        int program = GLSMPrograms.glCreateProgram();
        int vertex = GLSMPrograms.glCreateShader(GL20.GL_VERTEX_SHADER);
        int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            String vertexSource = """
                #version 330 core
                void main() { float sample = 1.0; gl_Position = vec4(sample); }
                """;
            String fragmentSource = """
                #version 330 core
                out vec4 color;
                uniform float %1$s[2];
                void main() { color = vec4(%1$s[0] + %1$s[1]); }
                """.formatted(identifier);
            GLSMPrograms.glShaderSource(vertex, vertexSource);
            GLSMPrograms.glShaderSource(fragment, fragmentSource);
            GLSMPrograms.glCompileShader(vertex);
            GLSMPrograms.glCompileShader(fragment);
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glAttachShader(program, fragment);
            ProgramBinaryCache.markRetrievable(program);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            checkAlias(program, identifier);

            var binary = BufferUtils.createByteBuffer(GL20.glGetProgrami(program, GL41.GL_PROGRAM_BINARY_LENGTH));
            var length = BufferUtils.createIntBuffer(1);
            var format = BufferUtils.createIntBuffer(1);
            GLSMPrograms.glGetProgramBinary(program, length, format, binary);
            binary.limit(length.get(0));
            var key = ProgramBinaryCache.key().stage(GL20.GL_VERTEX_SHADER, vertexSource).stage(GL20.GL_FRAGMENT_SHADER, fragmentSource);
            assertTrue(ShaderDiskCache.putBlob(key.diskKey(), Integer.toString(format.get(0)), ShaderCacheIO.toHeap(binary)));
            int cached = ProgramBinaryCache.load(key);
            assertNotEquals(0, cached);
            try {
                checkAlias(cached, identifier);
                GLSMPrograms.glProgramBinary(cached, format.get(0), binary);
                assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(cached, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(cached));
                assertEquals(-1, RenderSystem.getUniformLocation(cached, "sample[1]"));
            } finally {
                GLSMPrograms.glDeleteProgram(cached);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
            ProgramBinaryCache.resetForTesting();
            ShaderDiskCache.resetForTesting();
        }
    }

    private static void checkAlias(int program, String identifier) {
        int linked = GL20.glGetUniformLocation(program, "actinium_renamed_sample[1]");
        assertTrue(linked >= 0);
        assertEquals(linked, RenderSystem.getUniformLocation(program, identifier + "[1]"));
        assertEquals(identifier.equals("sample") ? linked : -1, GLSMPrograms.glGetUniformLocation(program, "sample[1]"));
    }
}
