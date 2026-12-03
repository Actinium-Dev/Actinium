package com.gtnewhorizons.angelica.glsm;

import com.dhj.actinium.render.BufferBuilderStreamingDrawer;
import com.dhj.actinium.render.VanillaBufferBuilderRenderer;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TexEnvStateTransitionGLTest extends GLStateManagerIntegrationFixture {
    private boolean pending;
    private int flushes;
    private int texture;
    private final ByteBuffer pixel = BufferUtils.createByteBuffer(4);

    @BeforeEach
    void prepare() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("TexEnvStateTransitionGLTest");
        GLStateManager.recreateDefaultVertexArray();
        BatchStateGuard.flush = null;
        BatchStateGuard.drawFlush = null;
        ShaderManager.enable();
        GLSMRasterizer.glViewport(0, 0, 64, 64);
        for (int cap : new int[]{GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE, GL11.GL_LIGHTING,
            GL11.GL_FOG, GL11.GL_BLEND, GL11.GL_ALPHA_TEST, GL11.GL_SCISSOR_TEST}) {
            GLSMEnable.glDisable(cap);
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        ByteBuffer white = BufferUtils.createByteBuffer(4);
        white.putInt(-1).flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, white);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glOrtho(0, 64, 0, 64, -1, 1);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLStateManager.getTextures().getTexEnvState(0).reset();
        GLStateManager.ctx().fragmentGeneration++;
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        GL11.glClearColor(0, 0, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        BatchStateGuard.flush = () -> {
            if (!pending) return;
            pending = false;
            flushes++;
            drawQuad(4);
        };
    }

    @AfterEach
    void cleanup() {
        pending = false;
        BatchStateGuard.flush = null;
        GLStateManager.cancelExitCapture();
        DisplayListManager.abortIfLeaked();
        GL11.glFinish();
        BufferBuilderStreamingDrawer.endFrame();
        BufferBuilderStreamingDrawer.destroy();
        GLSMTextures.glDeleteTextures(texture);
        GL20.glUseProgram(0);
        ShaderManager.getInstance().deactivate();
        ShaderManager.getInstance().invalidateProgram();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @AfterAll
    static void releasePrograms() {
        ShaderManager.getInstance().destroy();
    }

    @Test
    void matchingScalarAndColorKeepPendingGeometryAndShaderSelection() {
        pending = true;
        int generation = GLStateManager.ctx().fragmentGeneration;
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, 1);
        IntBuffer source = BufferUtils.createIntBuffer(1).put(0, GL11.GL_TEXTURE);
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB, source);
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(0, 0, 0, 0));
        assertTrue(pending);
        assertEquals(0, flushes);
        assertEquals(generation, GLStateManager.ctx().fragmentGeneration);
        BatchStateGuard.beforeChange();
        assertPixel(12, 12, 255, 0, 0);
    }

    @Test
    void changedScalarDrawsEarlierVerticesBeforeChangingTheShader() {
        pending = true;
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_REPLACE);
        assertFalse(pending);
        assertEquals(1, flushes);
        drawQuad(36);
        assertPixel(12, 12, 255, 0, 0);
        assertPixel(44, 12, 255, 255, 255);
    }

    @Test
    void changedBufferColorDrawsEarlierVerticesWithTheirOriginalConstant() {
        constantColorMode();
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(1, 0, 0, 1));
        pending = true;
        FloatBuffer next = color(0, 0, 1, 1);
        int position = next.position();
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, next);
        assertEquals(position, next.position());
        assertFalse(pending);
        assertEquals(1, flushes);
        drawQuad(36);
        assertPixel(12, 12, 255, 0, 0);
        assertPixel(44, 12, 0, 0, 255);
    }

    @Test
    void textureAttributeScopeRestoresBothScalarAndColorState() {
        constantColorMode();
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(0, 1, 0, 1));
        int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_TEXTURE_BIT));
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_REPLACE);
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(0, 0, 1, 1));
        GLSMAttribStack.popStateTo(depth);
        assertEquals(GL13.GL_COMBINE, GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));
        drawQuad(4);
        assertPixel(12, 12, 0, 255, 0);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE})
    void listsRecordMatchingValuesAndOwnColorsAcrossDifferentReplayState(int mode) {
        constantColorMode();
        FloatBuffer savedColor = color(0, 1, 0, 1);
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, savedColor);
        int list = GLSMDraws.glGenLists(1);
        try {
            GLSMDraws.glNewList(list, mode);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, savedColor);
            GLSMDraws.glEndList();
            savedColor.put(0, 1).put(1, 0);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_REPLACE);
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(0, 0, 1, 1));
            GLSMDraws.glCallList(list);
            drawQuad(4);
            assertPixel(12, 12, 0, 255, 0);
        } finally {
            GLSMDraws.glDeleteLists(list, 1);
        }
    }

    @Test
    void compileOnlyDefersChangedStateUntilReplay() {
        int list = GLSMDraws.glGenLists(1);
        try {
            GLSMDraws.glNewList(list, GL11.GL_COMPILE);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_REPLACE);
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(0, 1, 0, 1));
            GLSMDraws.glEndList();
            drawQuad(4);
            GLSMDraws.glCallList(list);
            drawQuad(36);
            assertPixel(12, 12, 255, 0, 0);
            assertPixel(44, 12, 255, 255, 255);
        } finally {
            GLSMDraws.glDeleteLists(list, 1);
        }
    }

    @Test
    void matchingWritesStillRejectExitCaptureThatCannotRestoreTexEnv() {
        ExitState exit = new ExitState();
        GLStateManager.beginExitCapture(exit);
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        assertFalse(GLStateManager.finishExitCapture(exit));
        GLStateManager.beginExitCapture(exit);
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color(0, 0, 0, 0));
        assertFalse(GLStateManager.finishExitCapture(exit));
    }

    private static void constantColorMode() {
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, GL11.GL_REPLACE);
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB, GL13.GL_CONSTANT);
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_ALPHA, GL11.GL_REPLACE);
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_ALPHA, GL13.GL_CONSTANT);
    }

    private static FloatBuffer color(float red, float green, float blue, float alpha) {
        return BufferUtils.createFloatBuffer(4).put(new float[]{red, green, blue, alpha}).flip();
    }

    private static void drawQuad(float left) {
        BufferBuilder buffer = new BufferBuilder(80);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        buffer.pos(left, 4, 0).tex(0, 0).color(255, 0, 0, 255).endVertex();
        buffer.pos(left + 20, 4, 0).tex(1, 0).color(255, 0, 0, 255).endVertex();
        buffer.pos(left + 20, 24, 0).tex(1, 1).color(255, 0, 0, 255).endVertex();
        buffer.pos(left, 24, 0).tex(0, 1).color(255, 0, 0, 255).endVertex();
        buffer.finishDrawing();
        VanillaBufferBuilderRenderer.draw(buffer, "TexEnv transition test");
    }

    private void assertPixel(int x, int y, int red, int green, int blue) {
        GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 2, "red");
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), 2, "green");
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 2, "blue");
    }
}
