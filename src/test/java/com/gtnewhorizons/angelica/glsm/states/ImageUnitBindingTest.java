package com.gtnewhorizons.angelica.glsm.states;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ImageUnitBindingTest {

    @Test
    void resetRestoresDefaultsAfterABind() {
        final ImageUnitBinding binding = new ImageUnitBinding();
        binding.setBinding(7, 2, true, 3, GL15.GL_READ_WRITE, GL30.GL_RGBA8);
        binding.reset();
        assertEquals(0, binding.getTexture());
        assertEquals(0, binding.getLevel());
        assertFalse(binding.isLayered());
        assertEquals(GL15.GL_READ_ONLY, binding.getAccess());
        assertEquals(GL30.GL_R8, binding.getFormat());
    }
}
