package com.dhj.actinium.config;

import com.dhj.actinium.runtime.ActiniumRuntime;

public final class ActiniumRuntimeOptions {
    private static final byte CONFIGURED = -1;
    private static final byte ENABLED = 1;
    // JVM overrides are fixed at startup; GUI values remain live when no override is supplied.
    private static final byte ALLOW_DIRECT_MEMORY_ACCESS = startupOverride("actinium.allowDirectMemoryAccess");
    private static final byte MODEL_RENDERER_BATCHING = startupOverride("actinium.modelRendererBatching");
    private static final byte MODEL_RENDERER_DISPLAY_LISTS = startupOverride("actinium.modelRendererDisplayLists");
    private static final byte FAST_LIT_ITEM_RENDERING = startupOverride("actinium.fastLitItemRendering");
    private static final byte FAST_LIT_ITEM_DISPLAY_LISTS = startupOverride("actinium.fastLitItemDisplayLists");
    private static final byte DEFERRED_PARTICLE_BATCHING = startupOverride("actinium.deferredParticleBatching");
    private static final String PERF_DEBUG_PROPERTY = "actinium.perfDebug";
    private static final String PBR_DEBUG_PROPERTY = "actinium.pbrDebug";

    private ActiniumRuntimeOptions() {
    }

    public static boolean allowDirectMemoryAccess() {
        return ALLOW_DIRECT_MEMORY_ACCESS == CONFIGURED
            ? ActiniumRuntime.options().advanced.allowDirectMemoryAccess : ALLOW_DIRECT_MEMORY_ACCESS == ENABLED;
    }

    public static boolean useModelRendererBatching() {
        return MODEL_RENDERER_BATCHING == CONFIGURED
            ? ActiniumRuntime.options().advanced.useModelRendererBatching : MODEL_RENDERER_BATCHING == ENABLED;
    }

    public static boolean useModelRendererDisplayLists() {
        return MODEL_RENDERER_DISPLAY_LISTS == CONFIGURED
            ? ActiniumRuntime.options().advanced.useModelRendererDisplayLists : MODEL_RENDERER_DISPLAY_LISTS == ENABLED;
    }

    public static boolean useFastLitItemRendering() {
        return FAST_LIT_ITEM_RENDERING == CONFIGURED
            ? ActiniumRuntime.options().advanced.useFastLitItemRendering : FAST_LIT_ITEM_RENDERING == ENABLED;
    }

    public static boolean useFastLitItemDisplayLists() {
        return FAST_LIT_ITEM_DISPLAY_LISTS == CONFIGURED
            ? ActiniumRuntime.options().advanced.useFastLitItemDisplayLists : FAST_LIT_ITEM_DISPLAY_LISTS == ENABLED;
    }

    public static boolean useDeferredParticleBatching() {
        return DEFERRED_PARTICLE_BATCHING == CONFIGURED
            ? ActiniumRuntime.options().advanced.enableDeferredBatching : DEFERRED_PARTICLE_BATCHING == ENABLED;
    }

    private static byte startupOverride(String property) {
        final String value = System.getProperty(property);
        return value == null ? CONFIGURED : Boolean.parseBoolean(value) ? ENABLED : 0;
    }

    public static boolean resolvePerfDebugEnabled(boolean configuredEnabled) {
        String override = System.getProperty(PERF_DEBUG_PROPERTY);
        if (override != null) {
            return Boolean.parseBoolean(override);
        }

        return configuredEnabled;
    }

    public static boolean pbrDebugEnabled() {
        try {
            return resolvePbrDebugEnabled(ActiniumRuntime.options().debug.enablePbrDebug);
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    public static boolean resolvePbrDebugEnabled(boolean configuredEnabled) {
        String override = System.getProperty(PBR_DEBUG_PROPERTY);
        if (override != null) {
            return Boolean.parseBoolean(override);
        }

        return configuredEnabled;
    }
}
