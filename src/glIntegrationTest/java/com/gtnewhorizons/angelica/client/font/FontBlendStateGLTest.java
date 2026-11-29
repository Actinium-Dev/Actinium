package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FontBlendStateGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void retainsDistinctOffAndOnDrawsUntilSubmission() {
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
        GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_REVERSE_SUBTRACT);
        var off = new FontBlendState();
        off.capture(true, false, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        var on = new FontBlendState();
        on.capture(true, true, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        assertFalse(off.sameAs(on));

        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_ADD);
        off.apply();
        assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        assertEquals(GL14.GL_FUNC_REVERSE_SUBTRACT, GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA));
        on.apply();
        assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        assertEquals(GL14.GL_FUNC_REVERSE_SUBTRACT, GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void keepsCallerBlendingForOffFontsAndUsesConfiguredFactorsForDefaultFonts() {
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFuncSeparate(GL11.GL_DST_ALPHA, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        var pack = new FontBlendState();
        pack.capture(true, false, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        var vanilla = new FontBlendState();
        vanilla.capture(false, false, GL11.GL_ONE, GL11.GL_ONE);
        GLSMEnable.glDisable(GL11.GL_BLEND);
        pack.apply();
        assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(GL11.GL_DST_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        vanilla.apply();
        assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }
}
