package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoreRasterStateIntegrationTest extends GLStateManagerIntegrationFixture {
    private boolean previousProfile;
    private boolean previousBypass;

    @BeforeAll
    static void createGlContext() {
        createGlContext(true);
    }

    @BeforeEach
    void readDriverProfile() {
        previousProfile = RenderSystem.isCoreProfile();
        previousBypass = GLStateManager.BYPASS_CACHE;
        // SDL exposes the live profile directly, without the game's LWJGL2 capability facade.
        RenderSystem.setContextProfile(GL11C.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK));
        assertTrue(RenderSystem.isCoreProfile());
        GLStateManager.BYPASS_CACHE = false;
    }

    @AfterEach
    void restoreSettings() {
        GLStateManager.BYPASS_CACHE = previousBypass;
        RenderSystem.setContextProfile(previousProfile ? GL32.GL_CONTEXT_CORE_PROFILE_BIT : 0);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_POINT_SMOOTH, GL11.GL_LINE_STIPPLE, GL11.GL_POLYGON_STIPPLE, GL11.GL_INDEX_LOGIC_OP})
    void emulatedFlagsSurviveCacheBypassAndAttributeRestore(int cap) {
        final boolean previous = GLSMEnable.glIsEnabled(cap);
        try {
            for (boolean bypass : new boolean[]{false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMEnable.glEnable(cap);
                assertState(cap, true);
                GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
                try {
                    GLSMEnable.glDisable(cap);
                    assertState(cap, false);
                } finally {
                    GLSMAttribStack.glPopAttrib();
                }
                assertState(cap, true);
                GLSMEnable.glDisable(cap);
                assertState(cap, false);
            }
        } finally {
            if (previous) GLSMEnable.glEnable(cap);
            else GLSMEnable.glDisable(cap);
        }
    }

    @Test
    void bypassKeepsNativeHintQueriesOnTheDriver() {
        final int previous = GL11C.glGetInteger(GL11.GL_LINE_SMOOTH_HINT);
        try {
            GLStateManager.BYPASS_CACHE = true;
            for (int mode : new int[]{GL11.GL_FASTEST, GL11.GL_NICEST}) {
                GL11C.glHint(GL11.GL_LINE_SMOOTH_HINT, mode);
                assertEquals(mode, GLSMQueries.glGetInteger(GL11.GL_LINE_SMOOTH_HINT));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11C.glGetError());
        } finally {
            GL11C.glHint(GL11.GL_LINE_SMOOTH_HINT, previous);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_FOG_HINT, GL11.GL_PERSPECTIVE_CORRECTION_HINT,
        GL11.GL_POINT_SMOOTH_HINT, GL14.GL_GENERATE_MIPMAP_HINT})
    void bypassReadsEmulatedHintsAndRejectsInvalidModesBeforeDispatch(int target) {
        final int previous = GLSMQueries.glGetInteger(target);
        final IntBuffer result = BufferUtils.createIntBuffer(16);
        try {
            GLStateManager.BYPASS_CACHE = true;
            for (int mode : new int[]{GL11.GL_DONT_CARE, GL11.GL_FASTEST, GL11.GL_NICEST}) {
                GLSMRasterizer.glHint(target, mode);
                assertEquals(mode, GLSMQueries.glGetInteger(target));
                assertEquals((float) mode, GLSMQueries.glGetFloat(target));
                GLSMQueries.glGetInteger(target, result);
                assertEquals(mode, result.get(0));
                assertEquals(GL11.GL_NO_ERROR, GL11C.glGetError());
            }
            GLSMRasterizer.glHint(target, -1);
            assertEquals(GL11.GL_NO_ERROR, GL11C.glGetError());
            assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError());
            assertEquals(GL11.GL_NICEST, GLSMQueries.glGetInteger(target));
        } finally {
            GLSMRasterizer.glHint(target, previous);
        }
    }

    @Test
    void bypassStillReadsNativeCapabilitiesFromDriver() {
        final boolean previous = GL11C.glIsEnabled(GL11.GL_DITHER);
        try {
            GLStateManager.BYPASS_CACHE = true;
            GL11C.glDisable(GL11.GL_DITHER);
            assertState(GL11.GL_DITHER, false);
            GL11C.glEnable(GL11.GL_DITHER);
            assertState(GL11.GL_DITHER, true);
        } finally {
            if (previous) GL11C.glEnable(GL11.GL_DITHER);
            else GL11C.glDisable(GL11.GL_DITHER);
        }
    }

    private static void assertState(int cap, boolean enabled) {
        final int expected = enabled ? GL11.GL_TRUE : GL11.GL_FALSE;
        assertEquals(enabled, GLSMEnable.glIsEnabled(cap));
        assertEquals(enabled, GLSMQueries.glGetBoolean(cap));
        assertEquals(expected, GLSMQueries.glGetInteger(cap));
        assertEquals((float) expected, GLSMQueries.glGetFloat(cap));
        assertEquals((double) expected, GLSMQueries.glGetDouble(cap));
        final ByteBuffer flags = BufferUtils.createByteBuffer(16);
        final IntBuffer integers = BufferUtils.createIntBuffer(16);
        GLSMQueries.glGetBoolean(cap, flags);
        GLSMQueries.glGetInteger(cap, integers);
        assertEquals(expected, flags.get(0));
        assertEquals(expected, integers.get(0));
        assertEquals(GL11.GL_NO_ERROR, GL11C.glGetError());
    }
}
