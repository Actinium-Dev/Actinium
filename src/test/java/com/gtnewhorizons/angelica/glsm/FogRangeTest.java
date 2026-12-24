package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.stacks.FogStateStack;
import com.gtnewhorizons.angelica.glsm.states.FogState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FogRangeTest {
    @Test
    void cloudFogProtectionFollowsTheSavedView() {
        FogStateStack fog = new FogStateStack(0);
        fog.setBlindnessFog(true);
        fog.captureSlot(0);

        fog.setBlindnessFog(false);
        assertFalse(fog.shouldPreserveCloudRange());
        assertTrue(fog.slotChanged(0));

        fog.restoreSlot(0);
        assertTrue(fog.shouldPreserveCloudRange());
    }

    @Test
    void fogStackRestoresTheOuterViewsRangeAndItsBaseState() {
        FogStateStack fog = new FogStateStack(0);
        fog.setFogMode(GL11.GL_EXP);
        fog.setStart(20.0F);
        fog.setEnd(160.0F);
        fog.setDensity(0.7F);
        FogState base = fog.copy();

        fog.setTemporaryLinearRange(1.0F, 6.0F);
        fog.captureSlot(0);
        FogState outer = fog.copy();
        assertTrue(fog.shouldPreserveCloudRange());

        fog.restoreRange();
        fog.setEnd(90.0F);
        fog.setTemporaryLinearRange(outer.getStart(), outer.getEnd());
        assertEquals(90.0F, fog.getBaseEnd());

        assertTrue(fog.slotChanged(0));
        fog.restoreSlot(0);
        assertTrue(outer.sameAs(fog));
        assertEquals(GL11.GL_LINEAR, fog.getFogMode());
        assertEquals(base.getEnd(), fog.getBaseEnd());
        assertEquals(base.getDensity(), fog.getDensity());

        fog.restoreRange();
        assertFalse(fog.hasTemporaryRange());
        assertTrue(base.sameAs(fog));
    }
}
