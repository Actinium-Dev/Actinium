package com.dhj.actinium.api.options;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/** Registers third-party boolean settings for the Actinium video options screen. */
public final class VideoSettings {
    private static final CopyOnWriteArrayList<BooleanOption> BOOLEAN_OPTIONS = new CopyOnWriteArrayList<>();

    private VideoSettings() {
    }

    /**
     * Starts building a localized boolean option for the registering mod's video settings tab.
     * Register the completed option during mod initialization.
     */
    public static BooleanOption.Builder booleanOption(String modId, String nameKey) {
        return new BooleanOption.Builder(
                Objects.requireNonNull(modId, "modId"),
                Objects.requireNonNull(nameKey, "nameKey"));
    }

    /** Returns an immutable snapshot of the registered boolean settings. */
    public static List<BooleanOption> booleanOptions() {
        return List.copyOf(BOOLEAN_OPTIONS);
    }

    static synchronized void register(BooleanOption option) {
        for (BooleanOption existing : BOOLEAN_OPTIONS) {
            if (existing.getModId().equals(option.getModId())
                    && existing.getNameKey().equals(option.getNameKey())) {
                throw new IllegalStateException("Video setting '" + option.getModId() + ":"
                        + option.getNameKey() + "' already registered");
            }
        }
        BOOLEAN_OPTIONS.add(option);
    }
}
