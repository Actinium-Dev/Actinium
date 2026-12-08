package com.gtnewhorizons.angelica.glsm.redirect;

/** Supplies the GUI choices before either class transformer is registered. */
public final class RedirectorDebugOptions {
    private static Snapshot snapshot = new Snapshot(false, false, false);

    private RedirectorDebugOptions() {}

    /** Receives effective choices from the DEBUG startup entry. */
    public static void configure(boolean debug, boolean logCalls, boolean classDump) {
        snapshot = new Snapshot(debug, logCalls, classDump);
    }

    public static boolean enableLogSpam() { return snapshot.logCalls; }
    public static boolean enableDebug() { return snapshot.debug; }
    public static boolean enableClassDump() { return snapshot.classDump; }

    private record Snapshot(boolean debug, boolean logCalls, boolean classDump) {}
}
