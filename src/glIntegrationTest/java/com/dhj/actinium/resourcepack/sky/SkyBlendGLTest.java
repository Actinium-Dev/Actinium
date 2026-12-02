package com.dhj.actinium.resourcepack.sky;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SkyBlendGLTest extends GLStateManagerIntegrationFixture {
    private int framebuffer;
    private int target;
    private int texture;
    private int vao;
    private int vertices;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.enable();
    }

    @AfterAll
    static void releaseShaders() {
        ShaderManager.getInstance().deactivate();
        ShaderManager.disable();
    }

    @BeforeEach
    void setUpTarget() {
        framebuffer = GL30.glGenFramebuffers();
        target = GLSMTextures.glGenTextures();
        texture = GLSMTextures.glGenTextures();
        vao = GLSMVertexInput.glGenVertexArrays();
        vertices = GLSMBuffers.glGenBuffers();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, target, 0);
        GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        var texel = BufferUtils.createFloatBuffer(4).put(new float[]{0.75F, 0.75F, 0.75F, 0.5F}).flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, 1, 1, 0, GL11.GL_RGBA, GL11.GL_FLOAT, texel);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
        var positions = BufferUtils.createFloatBuffer(6).put(new float[]{-1, -1, 3, -1, -1, 3}).flip();
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, positions, GL15.GL_STATIC_DRAW);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMVertexInput.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMRasterizer.glViewport(0, 0, 4, 4);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMEnable.glDisable(GL11.GL_ALPHA_TEST);
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1F);
        GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
        GLSMBlend.glClearColor(0.25F, 0.25F, 0.25F, 0.25F);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    @AfterEach
    void releaseTarget() {
        ShaderManager.getInstance().deactivate();
        GLSMVertexInput.glBindVertexArray(0);
        GLSMVertexInput.glDeleteVertexArrays(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMBuffers.glDeleteBuffers(vertices);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GL30.glDeleteFramebuffers(framebuffer);
        GLSMTextures.glDeleteTextures(texture);
        GLSMTextures.glDeleteTextures(target);
    }

    @ParameterizedTest
    @CsvSource({
            "alpha,false,0.375,0.25", "alpha,true,0.375,0.4375",
            "add,false,0.4375,0.3125", "add,true,0.4375,0.4375",
            "subtract,false,0.28125,0.375", "subtract,true,0.28125,0.625",
            "multiply,false,0.28125,0.25", "multiply,true,0.28125,0.4375",
            "dodge,false,0.625,0.75", "dodge,true,0.625,0.625",
            "burn,false,0.15625,0.125", "burn,true,0.15625,0.625",
            "screen,false,0.53125,0.625", "screen,true,0.53125,0.625",
            "overlay,false,0.1875,0.25", "overlay,true,0.1875,0.625",
            "replace,false,0.75,0.25", "replace,true,0.75,0.25",
            "color,false,0.1875,0.625", "none,false,0.75,0.25",
            "770 771,false,0.3125,0.625", "776 1,false,0.4375,0.625"
    })
    void drawsNamedAndNumericBlendModesThroughFixedFunctionShaders(String name, boolean legacy, float rgb, float alpha) {
        SkyBlend.parse(name, legacy).apply(0.5F);
        assertPixel(rgb, alpha);
    }

    @ParameterizedTest
    @CsvSource({"false,0.1,0.25,0.25", "true,0.1,0.75,0.05", "true,0.01,0.25,0.25"})
    void replacementAppliesBrightnessToAlphaAndUsesTheSelectedThreshold(boolean legacy, float brightness, float rgb, float alpha) {
        SkyBlend.parse("replace", legacy).apply(brightness);
        assertPixel(rgb, alpha);
    }

    @Test
    void capturedBlendColorAndAlphaStateSurviveADrawFailure() {
        GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
        GLStateManager.glColor4f(0.25F, 0.5F, 0.75F, 0.4F);
        assertThrows(IllegalStateException.class, () -> {
            GLStateManager.pushState(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT);
            try {
                SkyBlend.parse("replace", true).apply(0.5F);
                SkyBlend.parse("multiply", false).apply(0.25F);
                throw new IllegalStateException("sky draw failed");
            } finally {
                GLStateManager.popState();
            }
        });
        assertFalse(GLSMEnable.glIsEnabled(GL11.GL_BLEND));
        assertFalse(GLSMEnable.glIsEnabled(GL11.GL_ALPHA_TEST));
        assertEquals(0.1F, GLStateManager.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        assertEquals(0.25F, GLStateManager.getColor().getRed());
        assertEquals(0.4F, GLStateManager.getColor().getAlpha());
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static void assertPixel(float rgb, float alpha) {
        ShaderManager.getInstance().preDraw(0);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        for (int channel = 0; channel < 3; channel++) assertEquals(rgb, (pixel.get(channel) & 255) / 255F, 0.005F);
        assertEquals(alpha, (pixel.get(3) & 255) / 255F, 0.005F);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }
}
