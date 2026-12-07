package com.gtnewhorizons.angelica.debugger.runtime;

/** Uses the host JVM process API without the Java 8 process-enumeration replacement. */
public final class ProcessIdentity {
    private ProcessIdentity() {}

    /** Identifies the process that owns diagnostic files and lifecycle events. */
    public static long currentId() {
        return ProcessHandle.current().pid();
    }
}
