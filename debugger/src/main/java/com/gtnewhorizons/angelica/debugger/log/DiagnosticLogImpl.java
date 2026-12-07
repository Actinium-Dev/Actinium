package com.gtnewhorizons.angelica.debugger.log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.appender.FileAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;

/** Uses Log4j's file appender to preserve session output independently of the game's rolling log. */
public final class DiagnosticLogImpl implements DiagnosticLog {
    private final Path directory;
    private LoggerContext context;
    private SessionAppender appender;
    private Path file;

    public DiagnosticLogImpl(Path directory) { this.directory = directory; }

    @Override
    public synchronized void configure(boolean enabled) throws IOException {
        if (!enabled) {
            close();
        } else if (appender == null) {
            Files.createDirectories(directory);
            Path next = Files.createTempFile(directory, "session-", ".log");
            LoggerContext loggerContext = (LoggerContext) LogManager.getContext(false);
            FileAppender nextAppender = FileAppender.newBuilder().setName("Actinium diagnostic session")
                .setConfiguration(loggerContext.getConfiguration()).withFileName(next.toString())
                .withAppend(true).withBufferedIo(false).withImmediateFlush(true)
                .setLayout(PatternLayout.newBuilder().withCharset(StandardCharsets.UTF_8)
                    .withPattern("%d{ISO8601} [%t] %-5level %logger - %msg%n%throwable").build())
                .build();
            if (nextAppender == null) throw new IOException("Diagnostic appender initialization failed: " + next);
            nextAppender.start();
            SessionAppender receiver = new SessionAppender(nextAppender, next);
            receiver.start();
            loggerContext.getConfiguration().getRootLogger().addAppender(receiver, null, null);
            loggerContext.updateLoggers();
            context = loggerContext;
            file = next;
            appender = receiver;
        }
    }

    @Override
    public synchronized Snapshot snapshot() throws IOException {
        if (file == null) return null;
        return appender == null ? new Snapshot(file, Files.size(file)) : appender.snapshot();
    }

    @Override
    public synchronized void close() {
        if (appender != null) {
            context.getConfiguration().getRootLogger().removeAppender(appender.getName());
            context.updateLoggers();
            appender.stop();
            appender = null;
            context = null;
        }
    }

    private static final class SessionAppender extends AbstractAppender {
        private final FileAppender output;
        private final Path path;

        SessionAppender(FileAppender output, Path path) {
            super(output.getName(), null, null, true, Property.EMPTY_ARRAY);
            this.output = output;
            this.path = path;
        }

        @Override public synchronized void append(LogEvent event) { output.append(event); }

        synchronized Snapshot snapshot() throws IOException {
            output.getManager().flush();
            return new Snapshot(path, Files.size(path));
        }

        @Override public synchronized void stop() {
            output.stop();
            super.stop();
        }
    }
}
