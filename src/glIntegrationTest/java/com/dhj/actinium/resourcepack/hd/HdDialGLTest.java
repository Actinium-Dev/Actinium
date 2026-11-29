package com.dhj.actinium.resourcepack.hd;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdDialGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest
    @CsvSource({"alpha,770,771,true", "add,770,1,true", "subtract,775,0,true", "multiply,774,771,true",
            "dodge,1,1,true", "burn,0,769,true", "screen,1,769,true", "overlay,774,768,true", "color,774,768,true",
            "replace,1,0,false", "none,1,0,false", "770 771,770,771,true", "776 1,776,1,true"})
    void matchesFramebufferBlendingAndLayerTransforms(String blend, int sourceFactor, int destinationFactor, boolean enabled) throws Exception {
        BufferedImage base = image(false);
        BufferedImage layer = image(true);
        var properties = new Properties();
        properties.putAll(Map.of("source.0", "base", "source.1", "layer", "blend.1", blend,
                "scaleX.1", "-0.75", "scaleY.1", "1.25", "offsetX.1", "0.125", "offsetY.1", "-0.25",
                "rotationSpeed.1", "1.5", "rotationOffset.1", "13"));
        int[] actual = HdDial.parse(properties, path -> path.equals("base") ? base : layer).render(16, 16, 16);
        int framebuffer = GL30.glGenFramebuffers();
        int target = GL11.glGenTextures();
        int source = GL11.glGenTextures();
        int vao = GL30.glGenVertexArrays();
        int program = program();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 16, 16, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, target, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GLSMRasterizer.glViewport(0, 0, 16, 16);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
            GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
            GLSMBlend.glClearColor(0, 0, 0, 0);
            GLSMBlend.glBlendColor(0, 0, 0, 0);
            GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMPrograms.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "source"), 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, source);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMBlend.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            draw(program, base, 1, 1, 0, 0, 0);
            if (enabled) {
                GLSMBlend.glBlendFuncSeparate(sourceFactor, destinationFactor, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            } else {
                GLSMEnable.glDisable(GL11.GL_BLEND);
            }
            draw(program, layer, -0.75F, 1.25F, 0.125F, -0.25F, 37);
            var expected = BufferUtils.createIntBuffer(256);
            GL11.glReadPixels(0, 0, 16, 16, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, expected);
            for (int i = 0; i < actual.length; i++) {
                for (int shift = 0; shift <= 24; shift += 8) {
                    int difference = Math.abs((actual[i] >>> shift & 255) - (expected.get(i) >>> shift & 255));
                    assertTrue(difference <= 1, "pixel=" + i + ", channel=" + shift + ", cpu=" + Integer.toHexString(actual[i])
                            + ", framebuffer=" + Integer.toHexString(expected.get(i)));
                }
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
            GLSMVertexInput.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL30.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(source);
            GLSMTextures.glDeleteTextures(target);
        }
    }

    private static BufferedImage image(boolean needle) {
        var image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int color = needle ? (x < 4 ? 0x60c08040 : 0xa04080c0) : 0x80304060;
                if (needle && y < 2) color = 0x02ffffff;
                image.setRGB(x, y, color);
            }
        }
        return image;
    }

    private static void draw(int program, BufferedImage image, float sx, float sy, float x, float y, float angle) {
        var pixels = BufferUtils.createIntBuffer(64);
        pixels.put(image.getRGB(0, 0, 8, 8, null, 0, 8)).flip();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 8, 8, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
        GL20.glUniform4f(GL20.glGetUniformLocation(program, "transform"), sx, sy, x, y);
        GL20.glUniform1f(GL20.glGetUniformLocation(program, "angle"), (float) Math.toRadians(angle));
        GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
    }

    private static int program() {
        int vertex = shader(GL20.GL_VERTEX_SHADER, """
                #version 330 core
                uniform vec4 transform;
                uniform float angle;
                out vec2 uv;
                void main() {
                    vec2 p = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
                    uv = p * 0.5 + 0.5;
                    mat2 rotation = mat2(cos(angle), sin(angle), -sin(angle), cos(angle));
                    gl_Position = vec4((rotation * p) * transform.xy + transform.zw, 0.0, 1.0);
                }
                """);
        int fragment = shader(GL20.GL_FRAGMENT_SHADER, """
                #version 330 core
                uniform sampler2D source;
                in vec2 uv;
                out vec4 color;
                void main() {
                    color = texture(source, uv);
                    if (color.a <= 0.01) discard;
                }
                """);
        int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        return program;
    }

    private static int shader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
        return shader;
    }
}
