package com.dhj.actinium.config;

import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiniumRuntimeOptionsTest {
    private static final String PERF_DEBUG_PROPERTY = "actinium.perfDebug";
    private static final String PBR_DEBUG_PROPERTY = "actinium.pbrDebug";
    private final String originalPerfDebugProperty = System.getProperty(PERF_DEBUG_PROPERTY);
    private final String originalPbrDebugProperty = System.getProperty(PBR_DEBUG_PROPERTY);

    @AfterEach
    void restoreDebugProperties() {
        restoreProperty(PERF_DEBUG_PROPERTY, this.originalPerfDebugProperty);
        restoreProperty(PBR_DEBUG_PROPERTY, this.originalPbrDebugProperty);
    }

    @Test
    void usesConfiguredValueWithoutAnExplicitOverride() {
        System.clearProperty(PERF_DEBUG_PROPERTY);

        assertTrue(ActiniumRuntimeOptions.resolvePerfDebugEnabled(true));
        assertFalse(ActiniumRuntimeOptions.resolvePerfDebugEnabled(false));
    }

    @Test
    void explicitOverrideTakesPriorityOverConfiguredValue() {
        System.setProperty(PERF_DEBUG_PROPERTY, "true");
        assertTrue(ActiniumRuntimeOptions.resolvePerfDebugEnabled(false));

        System.setProperty(PERF_DEBUG_PROPERTY, "false");
        assertFalse(ActiniumRuntimeOptions.resolvePerfDebugEnabled(true));
    }

    @Test
    void usesConfiguredPbrDebugValueWithoutAnExplicitOverride() {
        System.clearProperty(PBR_DEBUG_PROPERTY);

        assertTrue(ActiniumRuntimeOptions.resolvePbrDebugEnabled(true));
        assertFalse(ActiniumRuntimeOptions.resolvePbrDebugEnabled(false));
    }

    @Test
    void explicitPbrDebugOverrideTakesPriorityOverConfiguredValue() {
        System.setProperty(PBR_DEBUG_PROPERTY, "true");
        assertTrue(ActiniumRuntimeOptions.resolvePbrDebugEnabled(false));

        System.setProperty(PBR_DEBUG_PROPERTY, "false");
        assertFalse(ActiniumRuntimeOptions.resolvePbrDebugEnabled(true));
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

    private static void restoreProperty(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
