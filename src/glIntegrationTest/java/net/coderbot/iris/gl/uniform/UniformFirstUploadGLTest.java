package net.coderbot.iris.gl.uniform;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UniformFirstUploadGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void firstZeroVectorOverridesTheShaderInitializer() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int program = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            uniform vec3 tint = vec3(1.0, 2.0, 3.0);
            out vec4 color;
            void main() { color = vec4(tint, 1.0); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            int location = GL20.glGetUniformLocation(program, "tint");
            float[] actual = new float[3];
            GL20.glGetUniformfv(program, location, actual);
            assertArrayEquals(new float[] {1, 2, 3}, actual);
            new Vector3Uniform(location, Vector3f::new).update();
            GL20.glGetUniformfv(program, location, actual);
            assertArrayEquals(new float[] {0, 0, 0}, actual);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
        }
    }
}
