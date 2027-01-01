package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CompositeVaryingsGLTest extends GLStateManagerIntegrationFixture {
    private static final int WIDTH = 11;
    private static final int HEIGHT = 7;

    @ParameterizedTest
    @ValueSource(strings = {"plain", "location", "block", "anonymous", "first"})
    void replayMatchesTheRasterizedTriangleStrip(String mode) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        boolean block = mode.equals("block");
        boolean location = mode.equals("location");
        boolean first = mode.equals("first");
        String outputs = block ? "layout(location=0) out Packed { vec2 uv; noperspective vec2 screen; flat int id; } vs;"
            : (location ? "layout(location=0) out vec2 transformed;" : "out vec2 uv;") + "noperspective out vec2 screen; flat out int id;";
        String inputs = block ? "layout(location=0) in Packed { vec2 uv; noperspective vec2 screen; flat int id; } fs;"
            : (location ? "layout(location=0) " : "") + "in vec2 uv; noperspective in vec2 screen; flat in int id;";
        if (mode.equals("anonymous")) {
            outputs = "out Packed { vec2 uv; noperspective vec2 screen; flat int id; };";
            inputs = "in Packed { vec2 uv; noperspective vec2 screen; flat int id; };";
        }
        String vertex = """
            #version 460 core
            layout(location=0) in vec3 pos;
            layout(location=2) in vec2 corner;
            uniform float scale;
            %s
            struct Corner { vec2 uv; };
            vec2 project(Corner q) { return vec2(q.uv.x * scale, 1.0 - q.uv.y); }
            void main() {
                float w = float(gl_VertexID + 1);
                gl_Position = vec4((pos.xy * 2.0 - 1.0) * w, 0.0, w);
                %s = project(Corner(corner));
                %sscreen = corner;
                %sid = gl_VertexID;
            }
            """.formatted(outputs, block ? "vs.uv" : location ? "transformed" : "uv", block ? "vs." : "", block ? "vs." : "");
        String fragment = """
            #version 460 core
            layout(std430, binding=0) buffer Samples { vec4 values[]; };
            uniform float scale;
            %s
            layout(location=0) out vec4 color;
            vec2 project(vec2 q) { return q + vec2(scale); }
            void main() {
                int index = 2 * (int(gl_FragCoord.y) * %d + int(gl_FragCoord.x));
                values[index] = vec4(project(%suv), %sscreen);
                values[index + 1] = vec4(%sid, gl_FragCoord.w, gl_FragCoord.z, 1);
                color = vec4(1);
            }
            """.formatted(inputs, WIDTH, block ? "fs." : "", block ? "fs." : "", block ? "fs." : "");
        compare(vertex, fragment, first);
    }

    @Test
    void vertexPositionControlsDepthAndCoverageWithoutVaryings() {
        assumeTrue(GL.getCapabilities().OpenGL46);
        String vertex = """
            #version 460 core
            layout(location=0) in vec3 pos;
            void main() {
                float w = float(gl_VertexID + 1);
                gl_Position = vec4(pos.xy * vec2(1.5, 2.0) - 1.0, pos.y * 0.5, 1.0) * w;
            }
            """;
        String fragment = """
            #version 460 core
            layout(std430, binding=0) buffer Samples { vec4 values[]; };
            layout(location=0) out vec4 color;
            void main() {
                int index = 2 * (int(gl_FragCoord.y) * %d + int(gl_FragCoord.x));
                values[index] = gl_FragCoord;
                values[index + 1] = vec4(1);
                color = vec4(1);
            }
            """.formatted(WIDTH);
        compare(vertex, fragment, false);
    }

    private static void compare(String vertex, String fragment, boolean first) {
        var result = RwImageStoreExtractor.tryExtractCompositeFragment(fragment, vertex, "composite");
        assertNotNull(result);
        int vao = GL30.glGenVertexArrays();
        int vertices = GL15.glGenBuffers();
        int data = GL15.glGenBuffers();
        int graphics = GL20.glCreateProgram();
        int compute = GL20.glCreateProgram();
        try {
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{1, 1, 0, 1, 1, 0, 0, 0}, GL15.GL_STATIC_DRAW);
            for (int attribute : new int[]{0, 2}) {
                GL20.glEnableVertexAttribArray(attribute);
                GL20.glVertexAttribPointer(attribute, 2, GL11.GL_FLOAT, false, 0, 0L);
            }
            attach(graphics, GL20.GL_VERTEX_SHADER, vertex);
            attach(graphics, GL20.GL_FRAGMENT_SHADER, fragment);
            attach(compute, GL43.GL_COMPUTE_SHADER, result.computeSource());
            GL32.glProvokingVertex(first ? GL32.GL_FIRST_VERTEX_CONVENTION : GL32.GL_LAST_VERTEX_CONVENTION);
            GL11.glViewport(0, 0, WIDTH, HEIGHT);
            float[] raster = run(graphics, data, false, first);
            float[] replay = run(compute, data, true, first);
            assertEquals(1.0f, raster[7]);
            assertArrayEquals(raster, replay, 0.00001f);
        } finally {
            GL20.glUseProgram(0);
            GL32.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GL30.glBindVertexArray(0);
            GL15.glDeleteBuffers(data);
            GL15.glDeleteBuffers(vertices);
            GL30.glDeleteVertexArrays(vao);
            GL20.glDeleteProgram(graphics);
            GL20.glDeleteProgram(compute);
        }
    }

    private static float[] run(int program, int buffer, boolean compute, boolean first) {
        GL20.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
        GL20.glUseProgram(program);
        GL20.glUniform1f(GL20.glGetUniformLocation(program, "scale"), 2.0f);
        float[] output = new float[WIDTH * HEIGHT * 8];
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
        GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, output, GL15.GL_DYNAMIC_READ);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
        if (compute) {
            GL20.glUniform2i(GL20.glGetUniformLocation(program, "_vg_target_size"), WIDTH, HEIGHT);
            GL20.glUniform2i(GL20.glGetUniformLocation(program, "_vg_viewport_end"), WIDTH, HEIGHT);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "_vg_first_provoking"), first ? 1 : 0);
            GL43.glDispatchCompute((WIDTH + 7) / 8, (HEIGHT + 7) / 8, 1);
        } else {
            GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        }
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, output);
        return output;
    }

    private static void attach(int program, int stage, String source) {
        int shader = GL20.glCreateShader(stage);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader) + source);
            GL20.glAttachShader(program, shader);
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}
