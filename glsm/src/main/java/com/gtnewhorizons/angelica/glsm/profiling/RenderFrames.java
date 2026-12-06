package com.gtnewhorizons.angelica.glsm.profiling;

/** Assigns one identity per main game loop for diagnostics and asynchronous submissions. */
public final class RenderFrames {
    private static long sequence;
    private static volatile long current = -1;

    private RenderFrames() {}

    /** Called once at the start of the main game loop, before backend submission. */
    public static long begin() {
        current = sequence++;
        return current;
    }

    /** Returns -1 for loading-screen presentation outside a main game loop. */
    public static long current() {
        return current;
    }

    /** Clears the main-loop identity after all of its synchronous callbacks finish. */
    public static void end() {
        current = -1;
    }
}
