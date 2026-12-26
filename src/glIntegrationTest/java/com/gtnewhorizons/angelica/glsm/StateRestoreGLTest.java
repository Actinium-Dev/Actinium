package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class StateRestoreGLTest extends GLStateManagerIntegrationFixture {
    private static final int TARGET = GL11.GL_TEXTURE_2D;

    @BeforeAll
    static void enableCaching() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("StateRestoreGLTest");
    }

    @Test
    void combinedStencilCallsRestoreTheBackFaceWhenTheFrontAlreadyMatches() {
        var state = GLStateManager.ctx().stencilState;
        try {
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_GREATER, 1, 0x3f);
            GLSMDepthStencilAlpha.glStencilMask(0x0f);
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_DECR, GL11.GL_INVERT);
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NEVER, 2, 0x0f);
            GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0xf0);
            GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_INCR);
            assertEquals(GL11.GL_NEVER, GL11.glGetInteger(GL20.GL_STENCIL_BACK_FUNC));
            assertEquals(GL11.GL_INCR, state.getZPassOpBack());

            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_GREATER, 1, 0x3f);
            GLSMDepthStencilAlpha.glStencilMask(0x0f);
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_DECR, GL11.GL_INVERT);
            assertEquals(GL11.GL_GREATER, state.getFuncBack());
            assertEquals(1, state.getRefBack());
            assertEquals(0x3f, state.getValueMaskBack());
            assertEquals(0x0f, state.getWriteMaskBack());
            assertEquals(GL11.GL_REPLACE, state.getFailOpBack());
            assertEquals(GL11.GL_DECR, state.getZFailOpBack());
            assertEquals(GL11.GL_INVERT, state.getZPassOpBack());
            assertEquals(GL11.glGetInteger(GL11.GL_STENCIL_FUNC), GL11.glGetInteger(GL20.GL_STENCIL_BACK_FUNC));
            assertEquals(GL11.glGetInteger(GL11.GL_STENCIL_WRITEMASK), GL11.glGetInteger(GL20.GL_STENCIL_BACK_WRITEMASK));
            assertEquals(GL11.GL_INVERT, GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, -1);
            GLSMDepthStencilAlpha.glStencilMask(-1);
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
        }
    }

    @Test
    void invalidBufferTargetDoesNotCreateAGenericBinding() {
        int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL11.GL_TEXTURE_2D, buffer);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError());
            assertFalse(GLStateManager.ctx().boundOtherBuffers.containsKey(GL11.GL_TEXTURE_2D));
        } finally {
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void invalidClearMaskIsRejectedEvenWithRasterizerDiscard() {
        GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
        try {
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_ACCUM_BUFFER_BIT);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
        } finally {
            GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL12.GL_TEXTURE_MIN_LOD, GL12.GL_TEXTURE_MAX_LOD, GL12.GL_TEXTURE_BASE_LEVEL,
        GL12.GL_TEXTURE_MAX_LEVEL, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_TEXTURE_MAG_FILTER,
        GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T})
    void integerRestoreAfterFloatWriteReachesTheDriver(int pname) {
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(TARGET, texture);
            int initial = GL11.glGetTexParameteri(TARGET, pname);
            int changed = switch (pname) {
                case GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_TEXTURE_MAG_FILTER -> GL11.GL_NEAREST;
                case GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T -> GL12.GL_CLAMP_TO_EDGE;
                default -> 3;
            };
            GLSMTextures.glTexParameteri(TARGET, pname, initial);
            GLSMTextures.glTexParameterf(TARGET, pname, changed);
            assertEquals(changed, GLSMTextures.glGetTexParameteri(TARGET, pname));
            assertEquals(changed, GL11.glGetTexParameteri(TARGET, pname));
            GLSMTextures.glTexParameteri(TARGET, pname, initial);
            assertEquals(initial, GL11.glGetTexParameteri(TARGET, pname));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMTextures.glBindTexture(TARGET, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void fractionalLodSurvivesIntegerQueriesAndLevelsRoundOnWrite() {
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(TARGET, texture);
            GLSMTextures.glTexParameterf(TARGET, GL12.GL_TEXTURE_MIN_LOD, -1.75f);
            GLSMTextures.glTexParameterf(TARGET, GL12.GL_TEXTURE_MAX_LOD, 2.5f);
            GLSMTextures.glTexParameterf(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 1.5f);
            assertEquals(-2, GLSMTextures.glGetTexParameteri(TARGET, GL12.GL_TEXTURE_MIN_LOD));
            assertEquals(3, GLSMTextures.glGetTexParameteri(TARGET, GL12.GL_TEXTURE_MAX_LOD));
            assertEquals(-1.75f, GLSMTextures.glGetTexParameterf(TARGET, GL12.GL_TEXTURE_MIN_LOD));
            assertEquals(2.5f, GLSMTextures.glGetTexParameterf(TARGET, GL12.GL_TEXTURE_MAX_LOD));
            assertEquals(2, GLSMTextures.glGetTexParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL));
            assertEquals(2.0f, GLSMTextures.glGetTexParameterf(TARGET, GL12.GL_TEXTURE_MAX_LEVEL));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMTextures.glBindTexture(TARGET, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }
}
