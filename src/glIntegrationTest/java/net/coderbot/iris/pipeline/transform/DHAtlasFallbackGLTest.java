package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DHAtlasFallbackGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void missingAtlasRendersWhiteAndKeepsModelPixelsUntilTheAtlasIsAvailable() {
        assumeTrue(GL.getCapabilities().OpenGL33);
        int previousVersion = TransformTestSupport.pinGlslVersion(330);
        int program = GL20.glCreateProgram();
        int vao = GL30.glGenVertexArrays();
        int texture = GL11.glGenTextures();
        try {
            var sources = TransformPatcher.patchDHTerrain("dh_atlas_fallback", """
                #version 330
                void main() {
                    vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
                }
                """, null, null, null, """
                #version 330
                out vec4 color;
                void main() {
                    color = vec4(dh_sampleTexture().rgb, dh_hasTexture() ? 1.0 : 0.5);
                }
                """, Object2ObjectMaps.emptyMap());
            attach(program, GL20.GL_VERTEX_SHADER, sources.get(PatchShaderType.VERTEX));
            attach(program, GL20.GL_FRAGMENT_SHADER, sources.get(PatchShaderType.FRAGMENT));
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "iris_DhHasOffsetData"), 1);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "dhBlockAtlas"), 0);
            GL30.glBindVertexArray(vao);
            GL30.glVertexAttribI4ui(GL20.glGetAttribLocation(program, "irisExtra"), 0, 0, 1, 0);
            GL30.glVertexAttribI4ui(GL20.glGetAttribLocation(program, "irisOffsetData"), 0, 0, 0, 1);
            GL30.glVertexAttribI4ui(GL20.glGetAttribLocation(program, "irisUvNormal"), 128, 128, 0, 0);

            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glClearColor(0, 0, 1, 1);
            upload(1, 1, 255, 255, 255, 255);
            assertPixel(draw(), 255, 255, 255, 128);
            upload(32, 16, 0, 255, 0, 255);
            assertPixel(draw(), 0, 255, 0, 255);
            upload(32, 16, 0, 255, 0, 0);
            assertPixel(draw(), 0, 0, 255, 255);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GL20.glUseProgram(0);
            GL20.glDeleteProgram(program);
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GL11.glDeleteTextures(texture);
            TransformTestSupport.restoreGlslVersion(previousVersion);
        }
    }

    private static void attach(int program, int stage, String source) {
        int shader = GL20.glCreateShader(stage);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
        } finally {
            GL20.glDeleteShader(shader);
        }
    }

    private static void upload(int width, int height, int red, int green, int blue, int alpha) {
        ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        for (int i = 0; i < width * height; i++) {
            pixels.put((byte) red).put((byte) green).put((byte) blue).put((byte) alpha);
        }
        pixels.flip();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
    }

    private static ByteBuffer draw() {
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        return pixel;
    }

    private static void assertPixel(ByteBuffer pixel, int red, int green, int blue, int alpha) {
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)));
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)));
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)));
        assertEquals(alpha, Byte.toUnsignedInt(pixel.get(3)), 1);
    }
}
