package com.dhj.actinium.debug;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiniumStartupDebugConfigTest {
    @Test
    void resolvesLwjglDebugFromPropertyOverrideOrConfiguredFallback() {
        assertTrue(ActiniumStartupDebugConfig.resolveLwjglDebug("true", false));
        assertTrue(ActiniumStartupDebugConfig.resolveLwjglDebug("TRUE", false));
        assertFalse(ActiniumStartupDebugConfig.resolveLwjglDebug("false", true));
        assertTrue(ActiniumStartupDebugConfig.resolveLwjglDebug(null, true));
        assertFalse(ActiniumStartupDebugConfig.resolveLwjglDebug(null, false));
    }

    @Test
    void loadsStartupDebugSnapshotFromCommentedJson5(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("actinium-options.json5"),
                "{\n"
                        + "  // Early startup debug switches\n"
                        + "  debug: {\n"
                        + "    enable_redirector_debug: true,\n"
                        + "    enable_lwjgl_debug: true,\n"
                        + "  },\n"
                        + "}\n", StandardCharsets.UTF_8);

        ActiniumStartupDebugConfig.Snapshot snapshot = ActiniumStartupDebugConfig.loadSnapshot(tempDir);
        assertTrue(snapshot.redirectorDebug());
        assertTrue(snapshot.enableLwjglDebug());
        assertFalse(snapshot.redirectorLogSpam());
        assertFalse(snapshot.classDump());
    }
}
