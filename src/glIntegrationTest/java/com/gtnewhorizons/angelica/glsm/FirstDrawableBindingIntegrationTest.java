package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class FirstDrawableBindingIntegrationTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @Test
    void outlandsMakesTheDrawableCurrentBeforeDisplayCreationReturns() {
        Object token = new Object();
        GLStateManager.bindDrawableContext(token, context);
        GLContextState drawable = GLStateManager.ctx();
        assertEquals(context, GLStateManager.getBoundContextHandle());
        for (var light : drawable.lightDataStates) {
            assertSame(light, drawable.stackById[light.stackId()]);
        }

        GLStateManager.bindDisplayContext(token, context);
        assertSame(GLStateManager.primaryContext(), GLStateManager.ctx());
        assertEquals(context, GLStateManager.getBoundContextHandle());
    }
}
