package com.dhj.actinium.compat.mmce;

import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MmceShaderPassTest {
    @Test
    void shadowVisitDoesNotQueueASecondModelForTheMainView() {
        assertTrue(MmceShaderPass.shouldQueueController());
        try {
            InternalShadowRenderingState.begin(new Matrix4f(), new Matrix4f());
            assertFalse(MmceShaderPass.shouldQueueController());
            InternalShadowRenderingState.end();
            assertTrue(MmceShaderPass.shouldQueueController());
        } finally {
            InternalShadowRenderingState.clear();
        }
    }

    @Test
    void keepsTheExistingShaderRouteWithoutInitializingIris() {
        assertTrue(MmceShaderPass.drawEmissionInline(true));
    }
}
