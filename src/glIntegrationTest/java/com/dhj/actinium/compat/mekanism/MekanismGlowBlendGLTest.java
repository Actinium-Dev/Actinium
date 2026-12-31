package com.dhj.actinium.compat.mekanism;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MekanismGlowBlendGLTest extends GLStateManagerIntegrationFixture {
    private final MekanismGlowBlendCompatImpl glow = new MekanismGlowBlendCompatImpl();

    @BeforeEach
    void prepare() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMBlend.enableBlend();
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
    }

    @AfterEach
    void restore() {
        BlendModeStorage.restoreBlend();
        GLSMBlend.disableBlend();
    }

    @Test
    void repeatedScopesRestoreTheCurrentPackInsteadOfThePreviousSnapshot() {
        for (int i = 0; i < 4; i++) {
            boolean enabled = (i & 1) != 0;
            BlendModeStorage.overrideBlend(enabled ? new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE) : null);
            glow.begin(true);
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertFactors(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            glow.end();
            assertEquals(enabled, GL11.glIsEnabled(GL11.GL_BLEND));
            if (enabled) assertFactors(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
            assertTrue(BlendModeStorage.isBlendLocked());
            BlendModeStorage.restoreBlend();
        }
    }

    @Test
    void nestedOverridesAndSkippedScopesKeepTheirOwnBlendFunctions() {
        BlendModeStorage.overrideBlend(null);
        glow.begin(true);
        BlendModeStorage.deferBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        glow.begin(true);
        glow.begin(false);
        glow.end();
        assertFactors(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        glow.end();
        assertFactors(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        glow.end();
        assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
        glow.end();
        assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
    }

    @Test
    void unsupportedOrDisabledVanillaBlendDoesNotReplacePackState() {
        BlendModeStorage.overrideBlend(null);
        BlendModeStorage.deferBlendModeToggle(false);
        glow.begin(true);
        assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
        glow.end();
        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.deferBlendFunc(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        glow.begin(true);
        assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
        glow.end();
    }

    @Test
    void indexedOnlyPassStillAcceptsDeferredChangesAfterGlow() {
        assumeTrue(GL.getCapabilities().OpenGL40 || GL.getCapabilities().GL_ARB_draw_buffers_blend);
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        BlendModeStorage.overrideBufferBlend(2, null);
        glow.begin(true);
        assertIndexedOverrides();
        glow.end();
        assertIndexedOverrides();
        BlendModeStorage.deferBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        BlendModeStorage.flushDeferredBlend();
        assertEquals(GL11.GL_SRC_COLOR, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, 0));
        assertIndexedOverrides();
    }

    @Test
    void nestedGlowRestoresBothGlobalAndIndexedPackOverrides() {
        assumeTrue(GL.getCapabilities().OpenGL40 || GL.getCapabilities().GL_ARB_draw_buffers_blend);
        BlendModeStorage.overrideBlend(null);
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        BlendModeStorage.overrideBufferBlend(2, null);
        glow.begin(true);
        assertIndexedOverrides();
        glow.begin(true);
        assertIndexedOverrides();
        glow.end();
        assertIndexedOverrides();
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        glow.end();
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertIndexedOverrides();
        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.flushDeferredBlend();
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertIndexedOverrides();
    }

    @Test
    void explicitBufferZeroBlendWinsWhileOtherTargetsDrawGlow() {
        assumeTrue(GL.getCapabilities().OpenGL40 || GL.getCapabilities().GL_ARB_draw_buffers_blend);
        BlendModeStorage.overrideBlend(null);
        BlendModeStorage.overrideBufferBlend(0, null);
        glow.begin(true);
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        assertEquals(GL11.GL_SRC_ALPHA, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, 1));
        glow.end();
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
    }

    @Test
    void batchFlushDuringGlowEntryKeepsTheNewPassBlend() {
        BlendModeStorage.overrideBlend(null);
        BlendModeStorage.overrideBufferBlend(1, null);
        BlendModeStorage.overrideBufferBlend(2, null);
        Runnable previous = BatchStateGuard.flush;
        BatchStateGuard.flush = () -> {
            BatchStateGuard.flush = previous;
            BlendModeStorage.restoreBlend();
            BlendModeStorage.overrideBlend(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
        };
        try {
            glow.begin(true);
            assertFactors(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            glow.end();
            assertFactors(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 2));
        } finally {
            BatchStateGuard.flush = previous;
        }
    }

    @Test
    void endingAnOldGlowDoesNotReplaceANewPass() {
        BlendModeStorage.overrideBlend(null);
        glow.begin(true);
        BlendModeStorage.restoreBlend();
        BlendModeStorage.overrideBlend(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
        glow.end();
        assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
        assertFactors(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
    }

    private static void assertIndexedOverrides() {
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        assertEquals(GL11.GL_ZERO, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, 1));
        assertEquals(GL11.GL_ONE, GL30.glGetIntegeri(GL14.GL_BLEND_DST_RGB, 1));
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 2));
    }

    private static void assertFactors(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        assertEquals(srcRgb, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(dstRgb, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(srcAlpha, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(dstAlpha, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
    }
}
