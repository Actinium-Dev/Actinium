package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Color4StackTest {
    @Test
    void aResetChangesRetainedStateWithoutChangingWhiteDrawInputs() {
        final Color4Stack color = new Color4Stack(0);
        color.setCurrent(1, 1, 1, 1, true);
        color.captureSlot(GLStateManager.RETAINED_SLOT);
        color.setCurrent(1, 1, 1, 1, false);
        assertTrue(color.slotChanged(GLStateManager.RETAINED_SLOT));
        assertFalse(color.modelInputsChanged(GLStateManager.RETAINED_SLOT));

        color.restoreSlot(GLStateManager.RETAINED_SLOT);
        assertTrue(color.isReset());
        assertFalse(color.slotChanged(GLStateManager.RETAINED_SLOT));
    }

    @Test
    void restoringTransparentColorPreservesTheUniformAndClearsTheReset() {
        final Color4Stack color = new Color4Stack(0);
        color.setCurrent(0.25F, 0.5F, 0.75F, 0, false);
        color.push();
        color.setCurrent(1, 1, 1, 1, true);
        color.pop();

        final FloatBuffer uniform = FloatBuffer.allocate(4);
        color.get(uniform);
        assertArrayEquals(new float[]{0.25F, 0.5F, 0.75F, 0}, uniform.array());
        assertFalse(color.isReset());
    }
}
