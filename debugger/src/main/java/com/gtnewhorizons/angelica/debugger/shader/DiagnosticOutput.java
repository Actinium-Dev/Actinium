package com.gtnewhorizons.angelica.debugger.shader;

import org.apache.logging.log4j.Level;

/** Publishes every diagnostic event with its severity and original failure. */
@FunctionalInterface
public interface DiagnosticOutput {
    /** Receives a Log4j-style parameterized message without suppressing repeated events. */
    void log(Level level, String message, Throwable failure, Object... arguments);
}
