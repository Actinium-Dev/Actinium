package com.gtnewhorizons.angelica.debugger.gpu;

/** Supplies context-local timestamp operations to the profiler and deterministic tests. */
public interface GpuQueryAccess {
    /** Returns an identity unique to the current context lifetime, or null for unsupported backends. */
    Object context();
    /** Reports timestamp counter precision; zero means unsupported. */
    int counterBits();
    /** Reads the current driver timestamp once to calibrate a new external timeline context. */
    long currentTimestamp();
    /** Allocates an unshared query name in the current context. */
    int create();
    /** Issues a GPU timestamp without waiting for its execution. */
    void timestamp(int query);
    /** Checks completion without reading a pending result. */
    boolean available(int query);
    /** Reads a timestamp after availability has been established. */
    long result(int query);
    /** Deletes the query while its owning context is current. */
    void delete(int query);
}
