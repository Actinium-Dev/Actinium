package com.gtnewhorizons.angelica.debugger.shader;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.message.ParameterizedMessage;

/** Publishes diagnostic messages through the game's configured logging backend. */
public final class LogDiagnosticOutputImpl implements DiagnosticOutput {
    private final Logger logger;

    public LogDiagnosticOutputImpl(String name) { logger = LogManager.getLogger(name); }

    @Override
    public void log(Level level, String message, Throwable failure, Object... arguments) {
        logger.log(level, new ParameterizedMessage(message, arguments), failure);
    }
}
