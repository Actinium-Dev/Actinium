package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FragmentDiscardGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(strings = {
        "cull();",
        "float value = nested();",
        "if (nested() > 0) bits[i + 2] = 4; else bits[i + 2] = 5;",
        "for (int k = 0; k < 2; k++) if (k == 0) cull();",
        "while (nested() > 0) { bits[i + 2] = 4; break; }",
        "switch (int(nested())) { case 1: break; default: bits[i + 2] = 5; }"
    })
    void helperDiscardPreservesEarlierWritesAndStopsOnlyThatPixel(String call) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        var replay = RwImageStoreExtractor.tryExtract("""
            #version 460 core
            layout(std430, binding=0) buffer OutBuf { int bits[]; };
            layout(location=0) out vec4 color;
            void cull() {
                int x = int(gl_FragCoord.x);
                bits[x] = 2;
                if (x == 0) discard;
                bits[x + 4] = 3;
            }
            float nested() {
                cull();
                bits[int(gl_FragCoord.x) + 4] = 3;
                return 1.0;
            }
            void main() {
                int i = int(gl_FragCoord.x);
                %s
                bits[i + 2] = 7;
                color = vec4(1);
            }
            """.formatted(call), PatchShaderType.FRAGMENT, "composite");
        assertNotNull(replay);
        int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        int program = GL20.glCreateProgram();
        int buffer = GL15.glGenBuffers();
        try {
            GL20.glShaderSource(shader, replay.computeSource());
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            GL20.glUseProgram(program);
            GL20.glUniform2i(GL20.glGetUniformLocation(program, "_vg_viewport_end"), 2, 1);
            int[] actual = new int[6];
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, actual, GL15.GL_DYNAMIC_READ);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
            GL43.glDispatchCompute(1, 1, 1);
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
            assertArrayEquals(new int[]{2, 2, 0, 7, 0, 3}, actual);
        } finally {
            GL20.glUseProgram(0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GL15.glDeleteBuffers(buffer);
            GL20.glDeleteProgram(program);
            GL20.glDeleteShader(shader);
        }
    }
}
