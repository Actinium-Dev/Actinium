package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.states.Color4;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Color4ClampTest {

    @Test
    void negativeComponentClampsToZero() {
        // GalaxySpace night sky: skyColor (≈0) - posY/400 (0.16 at y=64).
        assertEquals(0.0F, Color4.clamp01(-0.16F));
        assertEquals(0.0F, Color4.clamp01(-1.0F));
    }

    @Test
    void componentAboveOneClampsToOne() {
        assertEquals(1.0F, Color4.clamp01(1.5F));
        assertEquals(1.0F, Color4.clamp01(1.0F));
    }

    @Test
    void inRangeComponentPassesThroughUnchanged() {
        assertEquals(0.0F, Color4.clamp01(0.0F));
        assertEquals(0.5F, Color4.clamp01(0.5F));
    }
}
