package com.gtnewhorizons.angelica.glsm.debug;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Collects render-thread metrics with stable identities for independently registered providers. */
public final class GLSMPerfDebugHooks {
    private static final Map<Supplier<Map<String, Number>>, Long> statsProviders = new LinkedHashMap<>();
    private static long sequence;
    private static volatile Runnable enabledChangeListener = () -> {};

    private GLSMPerfDebugHooks() {}

    /** Reads each provider once without combining values from different worlds or caches. */
    public static Map<String, Number> getExtraStats() {
        Map<String, Number> values = new LinkedHashMap<>();
        statsProviders.forEach((provider, id) -> provider.get().forEach(
            (name, value) -> values.put("provider." + id + "." + name, value)));
        return Map.copyOf(values);
    }

    /** Registers a source and returns its identity, retained until that source is removed. */
    public static long addStatsProvider(Supplier<Map<String, Number>> provider) {
        return statsProviders.computeIfAbsent(Objects.requireNonNull(provider), ignored -> ++sequence);
    }

    /** Stops reading a source when its renderer is destroyed. */
    public static boolean removeStatsProvider(Supplier<Map<String, Number>> provider) {
        return statsProviders.remove(Objects.requireNonNull(provider)) != null;
    }

    /** Replaces all providers, or clears registration when the supplied source is null. */
    public static void setExtraStatsSupplier(Supplier<Map<String, Number>> supplier) {
        statsProviders.clear();
        if (supplier != null) addStatsProvider(supplier);
    }

    /** Installs the pipeline refresh required when shader counters change. */
    public static void setEnabledChangeListener(Runnable listener) {
        enabledChangeListener = listener != null ? listener : () -> {};
    }

    /** Resets provider windows before rebuilding instrumentation for the new selection. */
    public static void setConfiguredEnabled(boolean enabled) {
        if (GLSMPerfDebug.setConfiguredEnabled(enabled)) {
            statsProviders.keySet().forEach(Supplier::get);
            enabledChangeListener.run();
        }
    }
}
