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
            assertFalse(GLSMRasterizer.forwardHint(target, true));
            assertTrue(GLSMRasterizer.forwardHint(target, false));
        }
        assertTrue(GLSMRasterizer.forwardHint(GL11.GL_LINE_SMOOTH_HINT, true));
        assertFalse(GLSMRasterizer.forwardHint(GL11.GL_LINE_SMOOTH_HINT, false));
    }
}
