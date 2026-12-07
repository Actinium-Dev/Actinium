package com.dhj.actinium.debug.low;

import com.gtnewhorizons.angelica.debugger.log.DiagnosticLog;
import com.gtnewhorizons.angelica.debugger.log.DiagnosticLogImpl;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DiagnosticLogTest {
    @TempDir Path directory;

    @Test
    void retainsRepeatedUnicodeEventsAndSeparatesReenabledSessions() throws Exception {
        Logger logger = (Logger) LogManager.getLogger("Actinium log test");
        Level original = logger.getLevel();
        logger.setLevel(Level.INFO);
        try (DiagnosticLog log = new DiagnosticLogImpl(directory)) {
            assertNull(log.snapshot());
            log.configure(true);
            for (int i = 0; i < 1025; i++) logger.info("重复 / повтор");
            DiagnosticLog.Snapshot snapshot = log.snapshot();
            logger.info("after snapshot");
            log.configure(false);
            byte[] content = Files.readAllBytes(snapshot.path());
            String captured = new String(content, 0, Math.toIntExact(snapshot.bytes()), StandardCharsets.UTF_8);
            assertEquals(1025, captured.lines().filter(line -> line.endsWith("重复 / повтор")).count());
            assertFalse(captured.contains("after snapshot"));
            assertTrue(new String(content, StandardCharsets.UTF_8).contains("after snapshot"));
            log.configure(true);
            logger.info("next session");
            DiagnosticLog.Snapshot next = log.snapshot();
            assertNotEquals(snapshot.path(), next.path());
            assertTrue(Files.readString(next.path()).contains("next session"));
            assertFalse(Files.readString(next.path()).contains("重复 / повтор"));
        } finally {
            logger.setLevel(original);
        }
    }
}
