package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;

/** Supplies the diagnostic behavior belonging to this build variant. */
public final class DebugEntrypoint {
    public static void registerKeyBindings() {}
    private DebugEntrypoint() {}

    public static boolean isAvailable() {
        return false;
    }

    public static void initializeEarly() {
    }

    public static void initialize() {
    }

    public static List<String> mixinConfigs() {
        return List.of();
    }

    public static void registerStartupActions() {
    }

    public static void addPages(List<OptionPage> pages) {
    }

    public static void endFrame() {
    }

    public static void beginFrame() {
    }

    public static void completeFrame(boolean successful) {
    }

    public static void shutdown() {
    }
}
