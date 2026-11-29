package com.gtnewhorizons.angelica.glsm.debug;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.Objects;
import java.util.function.Supplier;

public final class GLSMPerfDebugHooks {
    /**
     * Providers run in registration order on the render thread.
     */
    private static final ObjectArrayList<Supplier<String>> statsProviders = new ObjectArrayList<>();
    private static volatile Runnable enabledChangeListener = () -> { };

    private GLSMPerfDebugHooks() {
    }

    public static String getExtraStats() {
        if (statsProviders.isEmpty()) {
            return "";
        }
        final StringBuilder sb = new StringBuilder();
        final var statsProvidersSize = statsProviders.size();
        final Object[] statsProvidersArray = statsProviders.elements();
        for (int providerIndex = 0; providerIndex < statsProvidersSize; providerIndex++) {
            Supplier<String> provider = (Supplier<String>) statsProvidersArray[providerIndex];
            final String stats = provider.get();
            if (stats == null || stats.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(stats);
        }
        return sb.toString();
    }

    /**
     * Registers an extra stats provider. Providers are invoked and concatenated into the
     * periodic report in registration order.
     */
    public static void addStatsProvider(Supplier<String> provider) {
        statsProviders.add(Objects.requireNonNull(provider, "provider"));
    }

    public static boolean removeStatsProvider(Supplier<String> provider) {
        return statsProviders.remove(Objects.requireNonNull(provider, "provider"));
    }

    /**
     * Legacy single-slot entry point: clears all registered providers and installs the given
     * one. A null supplier only clears the list.
     */
    public static void setExtraStatsSupplier(Supplier<String> supplier) {
        statsProviders.clear();
        if (supplier != null) {
            statsProviders.add(supplier);
        }
    }

    public static void setEnabledChangeListener(Runnable listener) {
        enabledChangeListener = listener != null ? listener : () -> { };
    }

    public static void setConfiguredEnabled(boolean enabled) {
        if (GLSMPerfDebug.setConfiguredEnabled(enabled)) {
            final var statsProviders2Size = statsProviders.size();
            final Object[] statsProviders2Array = statsProviders.elements();
            for (int providerIndex = 0; providerIndex < statsProviders2Size; providerIndex++) {
                Supplier<String> provider = (Supplier<String>) statsProviders2Array[providerIndex];
                provider.get();
            }
            enabledChangeListener.run();
        }
    }
}
