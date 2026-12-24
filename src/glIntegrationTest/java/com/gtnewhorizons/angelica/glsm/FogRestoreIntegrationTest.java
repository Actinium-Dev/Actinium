package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.states.FogState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FogRestoreIntegrationTest extends GLStateManagerIntegrationFixture {
    @Test
    void attributePopNotifiesListenersOfRestoredFog() {
        final List<FogState> changes = new ArrayList<>();
        GLSMHooks.FOG_STATE_CHANGE.addListener(event -> changes.add(GLSMFog.getFogState().copy()));
        GLSMAttribStack.glPushAttrib(GL11.GL_FOG_BIT | GL11.GL_ENABLE_BIT);
        try {
            GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
            GLSMFog.glFogf(GL11.GL_FOG_START, 16.0f);
            GLSMFog.glFogf(GL11.GL_FOG_END, 48.0f);
            GLSMFog.disableFog();
            final FogState outerFog = GLSMFog.getFogState().copy();

            GLSMAttribStack.glPushAttrib(GL11.GL_FOG_BIT | GL11.GL_ENABLE_BIT);
            try {
                GLSMFog.setTemporaryLinearRange(0.25f, 1.0f);
                GLSMFog.enableFog();
                changes.clear();
            } finally {
                GLSMAttribStack.glPopAttrib();
            }

            assertEquals(1, changes.size());
            assertTrue(outerFog.sameAs(changes.get(0)));
            assertTrue(outerFog.sameAs(GLSMFog.getFogState()));
            assertFalse(GLSMFog.getFogMode().isEnabled());

            GLSMAttribStack.glPushAttrib(GL11.GL_FOG_BIT);
            GLSMAttribStack.glPopAttrib();
            assertEquals(1, changes.size());
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }
}
