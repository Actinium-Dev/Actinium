package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Hint validation initializes GLStateManager, which queries the current OpenGL context.
class LegacyHintIntegrationTest extends GLStateManagerIntegrationFixture {
    @Test
    void coreEmulatesOnlyRemovedHintsWithValidModes() {
        for (int target : new int[]{GL11.GL_PERSPECTIVE_CORRECTION_HINT, GL11.GL_FOG_HINT,
                GL11.GL_POINT_SMOOTH_HINT, GL14.GL_GENERATE_MIPMAP_HINT}) {
            for (int mode : new int[]{GL11.GL_NICEST, GL11.GL_FASTEST, GL11.GL_DONT_CARE}) {
                assertFalse(GLSMRasterizer.forwardHint(target, mode, true));
                assertTrue(GLSMRasterizer.forwardHint(target, mode, false));
            }
            assertTrue(GLSMRasterizer.forwardHint(target, -1, true));
        }
        assertTrue(GLSMRasterizer.forwardHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_FASTEST, true));
        assertTrue(GLSMRasterizer.forwardHint(-1, GL11.GL_FASTEST, true));
        assertFalse(GLSMRasterizer.forwardHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_FASTEST, false));
    }
}
