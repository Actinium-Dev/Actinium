package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BloomAlphaGLTest extends GLStateManagerIntegrationFixture {
    private static final int SIZE = 4;
    private static final String IMAGE_VERTEX = """
        #version 120
        attribute vec2 position;
        varying vec2 textureCoords;
        void main() {
            gl_Position = vec4(position, 0.0, 1.0);
            textureCoords = position * 0.5 + 0.5;
        }
        """;
    private static final String IMAGE_COPY = """
        #version 120
        varying vec2 textureCoords;
        uniform sampler2D colourTexture;
        void main() {
            gl_FragColor = texture2D(colourTexture, textureCoords);
        }
        """;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest
    @CsvSource({"true,true,true,true", "false,true,false,true", "true,false,true,false"})
    void matchesZeroBloomImageCopyThroughDepthAndScissor(boolean red, boolean green, boolean blue, boolean alpha) {
        int fbo = GL30.glGenFramebuffers();
        int color = GL11.glGenTextures();
        int depth = GL11.glGenTextures();
        int combined = GL11.glGenTextures();
        int vao = GL30.glGenVertexArrays();
        int vertices = GL15.glGenBuffers();
        int copy = program(IMAGE_COPY);
        int masked = program(BloomAlphaMask.FRAGMENT);
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1, 1, -1, -1, 1, -1, 1, 1}, GL15.GL_STATIC_DRAW);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            uploadColor(color, false);
            // With no bloom the combine pass keeps RGB and supplies opaque alpha to IMAGE_F.
            uploadColor(combined, true);
            var depths = BufferUtils.createFloatBuffer(SIZE * SIZE);
            for (int i = 0; i < SIZE * SIZE; i++) depths.put(i % SIZE < SIZE / 2 ? 0.25f : 0.75f);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, SIZE, SIZE, 0,
                GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depths.flip());
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
            GLSMRasterizer.glScissor(0, 0, SIZE, SIZE / 2);
            GLSMBlend.glColorMask(red, green, blue, alpha);
            byte[] initial = pixels();
            float[] initialDepth = readDepth();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, combined);
            GLSMPrograms.glUseProgram(copy);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
            byte[] reference = pixels();

            uploadColor(color, false);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMPrograms.glUseProgram(masked);
            BloomAlphaMask.draw(fbo, target -> {
                GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
                return target;
            });
            byte[] result = pixels();
            assertArrayEquals(reference, result);
            assertArrayEquals(initialDepth, readDepth());
            for (int i = 0; i < SIZE * SIZE; i++) {
                boolean visible = i % SIZE >= SIZE / 2 && i / SIZE < SIZE / 2;
                int offset = 4 * i;
                for (int c = 0; c < 3; c++) assertEquals(initial[offset + c], result[offset + c]);
                assertEquals(alpha && visible ? 255 : Byte.toUnsignedInt(initial[offset + 3]),
                    Byte.toUnsignedInt(result[offset + 3]), "alpha at pixel " + i);
            }
            assertMask(red, green, blue, alpha);
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(copy);
            GL20.glDeleteProgram(masked);
            GLSMVertexInput.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GL15.glDeleteBuffers(vertices);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL30.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(color);
            GLSMTextures.glDeleteTextures(depth);
            GLSMTextures.glDeleteTextures(combined);
        }
    }

    @Test
    void nestedBloomRestoresTheOuterShaderProgram() {
        final int outer = program(IMAGE_COPY);
        final int inner = program(BloomAlphaMask.FRAGMENT);
        try {
            assertFalse(BloomStateGuard.push());
            try {
                GLSMPrograms.glUseProgram(outer);
                assertTrue(BloomStateGuard.push());
                try {
                    GLSMPrograms.glUseProgram(inner);
                } finally {
                    BloomStateGuard.pop();
                }
                assertEquals(outer, GLSMPrograms.getActiveProgram());
                assertEquals(outer, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            } finally {
                BloomStateGuard.pop();
            }
            assertEquals(0, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GL20.glDeleteProgram(outer);
            GL20.glDeleteProgram(inner);
        }
    }

    @Test
    void failedDrawRestoresTrackedAndDriverMasks() {
        var failure = new IllegalStateException("interrupted image draw");
        GLSMBlend.glColorMask(true, false, true, true);
        try {
            assertSame(failure, assertThrows(IllegalStateException.class, () -> BloomAlphaMask.draw(this, target -> {
                assertMask(false, false, false, true);
                throw failure;
            })));
            assertMask(true, false, true, true);
        } finally {
            GLSMBlend.glColorMask(true, true, true, true);
        }
    }

    private static void assertMask(boolean red, boolean green, boolean blue, boolean alpha) {
        var mask = GLSMBlend.getColorMask();
        var driver = BufferUtils.createByteBuffer(4);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, driver);
        boolean[] expected = {red, green, blue, alpha};
        assertArrayEquals(expected, new boolean[]{mask.red, mask.green, mask.blue, mask.alpha});
        for (int i = 0; i < 4; i++) assertEquals(expected[i], driver.get(i) != 0);
    }

    private static void uploadColor(int texture, boolean opaque) {
        ByteBuffer data = BufferUtils.createByteBuffer(4 * SIZE * SIZE);
        for (int i = 0; i < SIZE * SIZE; i++) {
            data.put((byte) (15 + i)).put((byte) (100 - i)).put((byte) (205 + i)).put((byte) (opaque ? 255 : 7 * i));
        }
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data.flip());
    }

    private static byte[] pixels() {
        byte[] result = new byte[4 * SIZE * SIZE];
        var data = BufferUtils.createByteBuffer(result.length);
        GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        data.get(result);
        return result;
    }

    private static float[] readDepth() {
        float[] data = new float[SIZE * SIZE];
        GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, data);
        return data;
    }

    private static int program(String fragment) {
        int program = GL20.glCreateProgram();
        attach(program, GL20.GL_VERTEX_SHADER, IMAGE_VERTEX);
        attach(program, GL20.GL_FRAGMENT_SHADER, fragment);
        GL20.glBindAttribLocation(program, 0, "position");
        GL20.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
        return program;
    }

    private static void attach(int program, int type, String source) {
        int shader = GL20.glCreateShader(type);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}
