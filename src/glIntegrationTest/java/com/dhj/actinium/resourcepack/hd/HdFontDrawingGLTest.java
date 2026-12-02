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
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdFontDrawingGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void restoresNestedBlendStateAfterFailureAndKeepsVanillaAlphaTestEnabled() {
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMEnable.glDisable(GL11.GL_ALPHA_TEST);
        GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
        HdFontDrawing.draw(true, () -> {
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
            assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
            GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
            assertThrows(IllegalStateException.class, () -> HdFontDrawing.draw(true, () -> {
                assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
                GLStateManager.enableAlphaTest();
                throw new IllegalStateException("glyph draw failed");
            }));
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
            assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
            return null;
        });
        assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        assertTrue(GLSMEnable.glIsEnabled(GL11.GL_ALPHA_TEST));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void drawsFractionalAlphaAndLeavesBlendOffDrawsUnderCallerControl() {
        int framebuffer = GL30.glGenFramebuffers();
        int texture = GL11.glGenTextures();
        int vao = GL30.glGenVertexArrays();
        int program = program();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GLSMRasterizer.glViewport(0, 0, 4, 4);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
            GLSMBlend.glClearColor(0.25F, 0.25F, 0.25F, 1);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMPrograms.glUseProgram(program);
            HdFontDrawing.draw(true, () -> {
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                return null;
            });
            assertEquals(0.5F, redPixel(), 0.01F);
            assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
            HdFontDrawing.draw(false, () -> {
                assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                return null;
            });
            assertEquals(0.75F, redPixel(), 0.01F);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
            GLSMVertexInput.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL30.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static float redPixel() {
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        return (pixel.get(0) & 255) / 255F;
    }

    private static int program() {
        int vertex = shader(GL20.GL_VERTEX_SHADER, """
                #version 330 core
                void main() {
                    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                }
                """);
        int fragment = shader(GL20.GL_FRAGMENT_SHADER, """
                #version 330 core
                out vec4 color;
                void main() { color = vec4(0.75, 0.75, 0.75, 0.5); }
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
