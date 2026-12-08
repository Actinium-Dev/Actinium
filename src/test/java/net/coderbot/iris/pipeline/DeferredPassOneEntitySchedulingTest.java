package net.coderbot.iris.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeferredPassOneEntitySchedulingTest {
    @Test
    void deferredPackWithoutTranslucentEntityProgramMovesPassOneBeforeDeferred() {
        assertTrue(DeferredWorldRenderingPipeline.shouldRenderPassOneEntitiesBeforeDeferred(true, false, false));
    }

    @Test
    void packWithTranslucentEntityProgramOrSeparateEntityDrawsKeepsPassOneLate() {
        assertFalse(DeferredWorldRenderingPipeline.shouldRenderPassOneEntitiesBeforeDeferred(true, true, false));
        assertFalse(DeferredWorldRenderingPipeline.shouldRenderPassOneEntitiesBeforeDeferred(true, false, true));
        assertFalse(DeferredWorldRenderingPipeline.shouldRenderPassOneEntitiesBeforeDeferred(true, true, true));
    }

    @Test
    void forwardPackWithoutDeferredPassesKeepsPassOneLate() {
        assertFalse(DeferredWorldRenderingPipeline.shouldRenderPassOneEntitiesBeforeDeferred(false, false, false));
        assertFalse(DeferredWorldRenderingPipeline.shouldRenderPassOneEntitiesBeforeDeferred(false, true, false));
    }
}
