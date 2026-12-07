package com.gtnewhorizons.angelica.debugger.tools;

import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.itt.Itt;

/** Prevents JGDT service discovery from loading tools before the user selects them. */
public final class JgdtBootstrap {
    private static volatile long revision;
    static {
        System.setProperty(Profiler.BACKENDS_PROPERTY, "none");
    }

    private JgdtBootstrap() {}

    /** Runs class initialization before the first use of the JGDT facade. */
    public static void initialize() {}

    /** Applies the saved native path before the first user-selected ITT initialization. */
    public static void configureIttPath(String path) {
        if (!path.isBlank()) System.setProperty(Itt.ITT_PATH_PROPERTY, path);
    }

    /** Invalidates thread labels after the selected output set changes. */
    public static void outputsChanged() { revision++; }
    /** Identifies the output selection last named by an instrumented thread. */
    public static long revision() { return revision; }
}
