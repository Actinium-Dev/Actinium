package com.gtnewhorizons.angelica.debugger.log;

import java.io.IOException;
import java.nio.file.Path;

/** Records every emitted log event during a diagnostic session without rotation or record limits. */
public interface DiagnosticLog extends AutoCloseable {
    /** Opens a new session file when enabled and releases it when disabled. */
    void configure(boolean enabled) throws IOException;

    /** Captures the complete file extent at this instant for asynchronous export. */
    Snapshot snapshot() throws IOException;

    /** Detaches the session appender and flushes its output. */
    @Override void close();

    /** Identifies a stable prefix ending at the capture instant, including every prior emitted event. */
    record Snapshot(Path path, long bytes) {}
}
