package net.coderbot.iris.gl.blending;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

    private static void assertBlend(int buffer, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        assertEquals(srcRgb, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, buffer));
        assertEquals(dstRgb, GL30.glGetIntegeri(GL14.GL_BLEND_DST_RGB, buffer));
        assertEquals(srcAlpha, GL30.glGetIntegeri(GL14.GL_BLEND_SRC_ALPHA, buffer));
        assertEquals(dstAlpha, GL30.glGetIntegeri(GL14.GL_BLEND_DST_ALPHA, buffer));
    }
}
