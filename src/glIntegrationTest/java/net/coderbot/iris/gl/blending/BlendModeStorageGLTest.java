package net.coderbot.iris.gl.blending;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlendModeStorageGLTest extends GLStateManagerIntegrationFixture {
    private DeferredBlendHandler previousHandler;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @BeforeEach
    void installBlendBridge() {
        BlendModeStorage.restoreDefaultBlendStateAccessForTesting();
        GLSMBlend.enableBlend();
        GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        previousHandler = GLSMHooks.blendHandler;
        GLSMHooks.blendHandler = new DeferredBlendHandler() {
            @Override
            public boolean isOverrideHeld() {
                return BlendModeStorage.isOverrideHeld();
            }

            @Override
            public boolean isBlendLocked() {
                return BlendModeStorage.isBlendLocked();
            }

            @Override
            public void deferBlendModeToggle(boolean enabled) {
                BlendModeStorage.deferBlendModeToggle(enabled);
            }

            @Override
            public void deferBlendFunc(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
                BlendModeStorage.deferBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
            }

            @Override
            public void flushDeferredBlend() {
                BlendModeStorage.flushDeferredBlend();
            }
        };
        GLStateManager.getBlendMode().setVanillaLayer(BlendModeStorage.ENABLE_LAYER);
        GLStateManager.getBlendState().setVanillaLayer(BlendModeStorage.FUNC_LAYER);
    }

    @AfterEach
    void restoreBlendBridge() {
        BlendModeStorage.restoreBlend();
        GLStateManager.getBlendMode().setVanillaLayer(null);
        GLStateManager.getBlendState().setVanillaLayer(null);
        GLSMHooks.blendHandler = previousHandler;
    }

    @Test
    void indexedBlendReplayKeepsThePassUntilAnExternalStateChange() {
        BlendState initial = GLStateManager.getBlendState().copy();
        BlendModeStorage.overrideBufferBlend(1, initial);
        BlendModeStorage.overrideBufferBlend(2, initial);
        GLSMBlend.disableBlend();

        Runnable previous = BatchStateGuard.flush;
        try {
            BatchStateGuard.flush = BlendModeStorage::restoreBlend;
            BlendModeStorage.flushDeferredBlend();
            assertTrue(BlendModeStorage.isBlendLocked());
            assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 2));

            GLSMEnable.glDisablei(GL11.GL_BLEND, 1);
        } finally {
            BatchStateGuard.flush = previous;
        }

        assertFalse(BlendModeStorage.isOverrideHeld());
        assertFalse(BlendModeStorage.isBlendLocked());
        assertFalse(BatchStateGuard.isSuspended());
        for (int index = 0; index < 3; index++) {
            assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, index));
        }
    }

    @Test
    void glintUpdatesUnspecifiedBuffersAndPreservesPackOverrides() {
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        BlendModeStorage.overrideBufferBlend(2, null);

        GLSMBlend.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
        BlendModeStorage.flushDeferredBlend();

        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertBlend(0, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        assertBlend(1, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 2));

        GLSMBlend.disableBlend();
        BlendModeStorage.flushDeferredBlend();

        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 2));
        assertBlend(1, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
    }

    @Test
    void restoreResetsIndexedFactorsEvenWhenGlobalFactorsAreUnchanged() {
        BlendModeStorage.overrideBufferBlend(0, new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        BlendModeStorage.overrideBufferBlend(1, null);

        BlendModeStorage.restoreBlend();

        for (int buffer = 0; buffer < 3; buffer++) {
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, buffer));
            assertBlend(buffer, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        }
    }

    @Test
    void globalOverrideKeepsItsStateUntilRestored() {
        BlendModeOverride.OFF.apply();
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));

        GLSMBlend.enableBlend();
        GLSMBlend.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
        BlendModeStorage.flushDeferredBlend();

        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        assertBlend(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);

        BlendModeStorage.restoreBlend();

        for (int buffer = 0; buffer < 3; buffer++) {
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, buffer));
            assertBlend(buffer, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        }
    }

    @Test
    void popEnableMaskKeepsPackOverrideUntilRelease() {
        GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
        try {
            BlendModeStorage.overrideBufferBlend(1, null);
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
        BlendModeStorage.flushDeferredBlend();
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        BlendModeStorage.restoreBlend();
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
    }

    @Test
    void outerPopRestoresIndexedStateAfterInnerPopSkipsIt() {
        GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_DST_COLOR, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
        GLSMEnable.glDisablei(GL11.GL_BLEND, 1);
        final int outer = GLSMAttribStack.pushState(StateSet.BATCH);
        try {
            final int inner = GLSMAttribStack.pushState(StateSet.BATCH);
            BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
            GLSMAttribStack.popStateTo(inner);
            assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
            assertBlend(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
            BlendModeStorage.restoreBlend();
            assertBlend(1, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        } finally {
            BlendModeStorage.restoreBlend();
            GLSMAttribStack.popStateTo(outer);
        }
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
        assertBlend(1, GL11.GL_DST_COLOR, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
    }

    @Test
    void retainedStateCapturedDuringPackOverrideDoesNotReapplyItAfterRelease() {
        final RetainedState retained = new RetainedState();
        final int depth = GLSMAttribStack.pushState(StateSet.BATCH);
        try {
            BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
            BlendModeStorage.overrideBufferBlend(2, null);
            GLSMAttribStack.retainModifiedState(depth, retained);
        } finally {
            GLSMAttribStack.popStateTo(depth);
            BlendModeStorage.restoreBlend();
        }

        GLSMAttribStack.applyRetainedState(retained);

        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 2));
        assertBlend(1, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
    }

    @Test
    void retainedIndexedBlendSkipsPackStateAndReplaysAfterRelease() {
        final RetainedState retained = new RetainedState();
        final int depth = GLSMAttribStack.pushState(StateSet.BATCH);
        try {
            GLSMBlend.glBlendFuncSeparatei(0, GL11.GL_DST_COLOR, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
            GLSMEnable.glDisablei(GL11.GL_BLEND, 0);
            GLSMAttribStack.retainModifiedState(depth, retained);
        } finally {
            GLSMAttribStack.popStateTo(depth);
        }
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertBlend(0, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);

        BlendModeStorage.overrideBufferBlend(0, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
        GLSMAttribStack.applyRetainedState(retained);
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertBlend(0, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);

        BlendModeStorage.restoreBlend();
        GLSMAttribStack.applyRetainedState(retained);
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertBlend(0, GL11.GL_DST_COLOR, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
        assertEquals(GL11.GL_DST_COLOR, GLSMQueries.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, 0));
        assertFalse(GLSMQueries.glGetBooleani(GL11.GL_BLEND, 0));
        assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
    }

    @Test
    void popColorBufferMaskRestoresBlendEquationAndColorMaskWhilePackBlendIsHeld() {
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
            GLSMBlend.glBlendEquation(GL14.GL_MAX);
            GLSMBlend.glColorMask(false, false, false, false);
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
        assertEquals(GL14.GL_FUNC_ADD, GL11.glGetInteger(GL14.GL_BLEND_EQUATION));
        final var mask = BufferUtils.createByteBuffer(4);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
        for (int channel = 0; channel < 4; channel++) assertEquals(GL11.GL_TRUE, mask.get(channel));
        assertBlend(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
    }

    private static void assertBlend(int buffer, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        assertEquals(srcRgb, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, buffer));
        assertEquals(dstRgb, GL30.glGetIntegeri(GL14.GL_BLEND_DST_RGB, buffer));
        assertEquals(srcAlpha, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_ALPHA, buffer));
        assertEquals(dstAlpha, GL30.glGetIntegeri(GL14.GL_BLEND_DST_ALPHA, buffer));
    }
}
