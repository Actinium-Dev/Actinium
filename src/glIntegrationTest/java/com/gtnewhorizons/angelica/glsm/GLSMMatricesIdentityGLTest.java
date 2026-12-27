package com.gtnewhorizons.angelica.glsm;

import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.Buffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GLSMMatricesIdentityGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
    }

    @BeforeEach
    void bindDisplay() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
    }

    @AfterEach
    void restoreState() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.cancelExitCapture();
        DisplayListManager.abortIfLeaked();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_MODELVIEW, GL11.GL_PROJECTION, GL11.GL_TEXTURE})
    void identityTransformsPreserveTheMatrixAndCaptureOnlyEffectiveExitState(int matrixMode) {
        GLSMMatrices.glMatrixMode(matrixMode);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glTranslatef(2, 3, 4);
        GLSMMatrices.glScalef(0.5f, 2, 3);
        final Matrix4f entry = new Matrix4f(GLSMMatrices.getMatrixStack());
        final int mvGeneration = GLSMMatrices.getMvGeneration();
        final int projGeneration = GLSMMatrices.getProjGeneration();
        final int texGeneration = GLSMMatrices.getTexMatrixGeneration();
        final ExitState state = new ExitState();

        GLStateManager.beginExitCapture(state);
        GLSMCurrentAttribs.glColor4f(0.25f, 0.5f, 0.75f, 1);
        identityTransforms();

        assertEquals(entry, GLSMMatrices.getMatrixStack());
        assertEquals(mvGeneration, GLSMMatrices.getMvGeneration());
        assertEquals(projGeneration, GLSMMatrices.getProjGeneration());
        assertEquals(texGeneration, GLSMMatrices.getTexMatrixGeneration());
        assertTrue(GLStateManager.finishExitCapture(state));

        GLSMMatrices.glTranslatef(5, 6, 7);
        final Matrix4f caller = new Matrix4f(GLSMMatrices.getMatrixStack());
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        assertTrue(GLStateManager.canApplyExitState(state));
        GLStateManager.applyExitState(state);

        assertEquals(caller, GLSMMatrices.getMatrixStack());
        assertEquals(0.25f, GLSMCurrentAttribs.getColor().getRed());
        assertEquals(0.5f, GLSMCurrentAttribs.getColor().getGreen());
        assertEquals(0.75f, GLSMCurrentAttribs.getColor().getBlue());
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE})
    void displayListsReplayRelativeTransformsAcrossIdentityCallsAndMatrixStackChanges(int mode) {
        final int list = GLSMDraws.glGenLists(1);
        try {
            GLSMMatrices.glTranslatef(2, 3, 4);
            final Matrix4f entry = new Matrix4f(GLSMMatrices.getMatrixStack());
            GLSMDraws.glNewList(list, mode);
            identityTransforms();
            GLSMMatrices.glTranslatef(0.25f, -0.5f, 0.75f);
            GLSMMatrices.glPushMatrix();
            GLSMMatrices.glScalef(3, 4, 5);
            identityTransforms();
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glScalef(0.5f, 2, 3);
            identityTransforms();
            GLSMDraws.glEndList();

            final Matrix4f afterCompilation = new Matrix4f(entry);
            if (mode == GL11.GL_COMPILE_AND_EXECUTE) {
                afterCompilation.translate(0.25f, -0.5f, 0.75f).scale(0.5f, 2, 3);
            }
            assertTrue(afterCompilation.equals(GLSMMatrices.getMatrixStack(), 1.0e-6f));

            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(8, 13, 21);
            final Matrix4f expected = new Matrix4f(GLSMMatrices.getMatrixStack())
                .translate(0.25f, -0.5f, 0.75f).scale(0.5f, 2, 3);
            GLSMDraws.glCallList(list);

            assertTrue(expected.equals(GLSMMatrices.getMatrixStack(), 1.0e-6f));
        } finally {
            if (DisplayListManager.isRecording()) GLSMDraws.glEndList();
            GLSMDraws.glDeleteLists(list, 1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE})
    void displayListLoadsDoubleMatrixAtBufferPosition(int mode) {
        final DoubleBuffer matrices = BufferUtils.createDoubleBuffer(32);
        new Matrix4d().translation(1, 0, 0).get(0, matrices);
        new Matrix4d().translation(2, 0, 0).get(16, matrices);
        assertDisplayListMatrixLoad(mode, matrices, () -> GLStateManager.glLoadMatrix(matrices));
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE})
    void displayListLoadsFloatMatrixAtBufferPosition(int mode) {
        final FloatBuffer matrices = BufferUtils.createFloatBuffer(32);
        new Matrix4f().translation(1, 0, 0).get(0, matrices);
        new Matrix4f().translation(2, 0, 0).get(16, matrices);
        assertDisplayListMatrixLoad(mode, matrices, () -> GLStateManager.glLoadMatrix(matrices));
    }

    private static void assertDisplayListMatrixLoad(int mode, Buffer matrices, Runnable load) {
        matrices.position(16).mark();
        final int list = GLSMDraws.glGenLists(1);
        try {
            GLSMDraws.glNewList(list, mode);
            load.run();
            GLSMDraws.glEndList();

            assertEquals(16, matrices.position());
            assertEquals(16, matrices.reset().position());
            assertEquals(mode == GL11.GL_COMPILE ? 0.0f : 2.0f, GLSMMatrices.getMatrixStack().m30());

            matrices.clear();
            GLSMMatrices.glLoadIdentity();
            GLSMDraws.glCallList(list);
            assertEquals(2.0f, GLSMMatrices.getMatrixStack().m30());
        } finally {
            if (DisplayListManager.isRecording()) GLSMDraws.glEndList();
            GLSMDraws.glDeleteLists(list, 1);
        }
    }

    @Test
    void disabledCachingLeavesMatricesUntouchedForIdentityAndEffectiveTransforms() {
        GLSMMatrices.glTranslatef(2, 3, 4);
        final Matrix4f entry = new Matrix4f(GLSMMatrices.getMatrixStack());
        final int generation = GLSMMatrices.getMvGeneration();
        GLStateManager.setDrawableGLHolder(null);
        assertFalse(GLStateManager.isCachingEnabled());

        identityTransforms();
        GLSMMatrices.glTranslatef(5, 6, 7);
        GLSMMatrices.glScaled(2, 3, 4);

        assertEquals(entry, GLSMMatrices.getMatrixStack());
        assertEquals(generation, GLSMMatrices.getMvGeneration());
    }

    private static void identityTransforms() {
        GLSMMatrices.glTranslatef(0.0f, -0.0f, 0.0f);
        GLSMMatrices.glTranslated(-0.0, 0.0, -0.0);
        GLSMMatrices.glTranslatef(0.0, -0.0, 0.0);
        GLSMMatrices.glScalef(1.0f, 1.0f, 1.0f);
        GLSMMatrices.glScaled(1.0, 1.0, 1.0);
        GLSMMatrices.glScalef(1.0, 1.0, 1.0);
    }
}
