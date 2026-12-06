package com.dhj.actinium.config;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiniumRuntimeOptionsTest {
    @AfterEach
    void resetCapability() {
        DebugCapabilities.install(false);
    }

    @Test
    void appliesSavedChoicesOnlyInDebugArtifacts() {
        DebugCapabilities.install(false);
        assertFalse(ActiniumRuntimeOptions.resolvePerfDebugEnabled(true));
        assertFalse(ActiniumRuntimeOptions.resolvePbrDebugEnabled(true));
        DebugCapabilities.install(true);
        assertTrue(ActiniumRuntimeOptions.resolvePerfDebugEnabled(true));
        assertTrue(ActiniumRuntimeOptions.resolvePbrDebugEnabled(true));
        assertFalse(ActiniumRuntimeOptions.resolvePerfDebugEnabled(false));
        assertFalse(ActiniumRuntimeOptions.resolvePbrDebugEnabled(false));
    }

    @Test
    void featureGettersReadGuiChangesAfterTheirFirstUse() {
        final SodiumGameOptions.AdvancedSettings options = ActiniumRuntime.options().advanced;
        final boolean[] previous = {options.allowDirectMemoryAccess, options.useModelRendererBatching,
            options.useModelRendererDisplayLists, options.useFastLitItemRendering,
            options.useFastLitItemDisplayLists, options.enableDeferredBatching};
        try {
            setFeatureOptions(options, false);
            assertFeatureOptions(false);
            setFeatureOptions(options, true);
            assertFeatureOptions(true);
        } finally {
            options.allowDirectMemoryAccess = previous[0];
            options.useModelRendererBatching = previous[1];
            options.useModelRendererDisplayLists = previous[2];
            options.useFastLitItemRendering = previous[3];
            options.useFastLitItemDisplayLists = previous[4];
            options.enableDeferredBatching = previous[5];
        }
    }

    private static void setFeatureOptions(SodiumGameOptions.AdvancedSettings options, boolean enabled) {
        options.allowDirectMemoryAccess = enabled;
        options.useModelRendererBatching = enabled;
        options.useModelRendererDisplayLists = enabled;
        options.useFastLitItemRendering = enabled;
        options.useFastLitItemDisplayLists = enabled;
        options.enableDeferredBatching = enabled;
    }

    private static void assertFeatureOptions(boolean expected) {
        assertEquals(expected, ActiniumRuntimeOptions.allowDirectMemoryAccess());
        assertEquals(expected, ActiniumRuntimeOptions.useModelRendererBatching());
        assertEquals(expected, ActiniumRuntimeOptions.useModelRendererDisplayLists());
        assertEquals(expected, ActiniumRuntimeOptions.useFastLitItemRendering());
        assertEquals(expected, ActiniumRuntimeOptions.useFastLitItemDisplayLists());
        assertEquals(expected, ActiniumRuntimeOptions.useDeferredParticleBatching());
    }

}
