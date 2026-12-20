package com.dhj.actinium.debug;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiniumStartupDebugConfigTest {
    @Test
    void normalArtifactKeepsStartupDiagnosticsDisabled() {
        assertFalse(ActiniumStartupDebugConfig.enableLwjglDebug());
        assertFalse(ActiniumStartupDebugConfig.enableRedirectorDebug());
        assertFalse(ActiniumStartupDebugConfig.enableRedirectorLogSpam());
        assertFalse(ActiniumStartupDebugConfig.enableClassDump());
        assertFalse(ActiniumStartupDebugConfig.enableRenderDoc());
        assertFalse(ActiniumStartupDebugConfig.enableRenderDocVulkanLayer());
        assertEquals("", ActiniumStartupDebugConfig.renderDocPath());
    }

    @Test
    void loadsStartupDebugSnapshotFromCommentedJson5(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("actinium-options.json5"),
                "{\n"
                        + "  // Early startup debug switches\n"
                        + "  debug: {\n"
                        + "    enable_redirector_debug: true,\n"
                        + "    enable_lwjgl_debug: true,\n"
                        + "    render_doc: true,\n"
                        + "    render_doc_vulkan_layer: true,\n"
                        + "    render_doc_path: 'D:/tools/renderdoc.dll',\n"
                        + "  },\n"
                        + "}\n", StandardCharsets.UTF_8);

        ActiniumStartupDebugConfig.Snapshot snapshot = ActiniumStartupDebugConfig.loadSnapshot(tempDir);
        assertTrue(snapshot.redirectorDebug());
        assertTrue(snapshot.enableLwjglDebug());
        assertFalse(snapshot.redirectorLogSpam());
        assertFalse(snapshot.classDump());
        assertTrue(snapshot.renderDoc());
        assertTrue(snapshot.renderDocVulkanLayer());
        assertEquals("D:/tools/renderdoc.dll", snapshot.renderDocPath());
    }

    @Test
    void prefersTomlOverLegacyFilesAndPreservesBackslashes(@TempDir Path tempDir) throws Exception {
        writeLegacyOptions(tempDir);
        Files.writeString(tempDir.resolve("actinium-options.toml"), """
                [debug]
                enable_redirector_debug = true
                enable_redirector_log_spam = true
                enable_redirector_class_dump = true
                enable_lwjgl_debug = false
                render_doc = true
                render_doc_vulkan_layer = true
                render_doc_path = 'D:\\tools\\Render Doc\\renderdoc.dll'
                """);

        var snapshot = ActiniumStartupDebugConfig.loadSnapshot(tempDir);
        assertTrue(snapshot.redirectorDebug());
        assertTrue(snapshot.redirectorLogSpam());
        assertTrue(snapshot.classDump());
        assertFalse(snapshot.enableLwjglDebug());
        assertTrue(snapshot.renderDoc());
        assertTrue(snapshot.renderDocVulkanLayer());
        assertEquals("D:\\tools\\Render Doc\\renderdoc.dll", snapshot.renderDocPath());
    }

    @Test
    void malformedTomlDisablesDiagnosticsAndPreservesFile(@TempDir Path tempDir) throws Exception {
        writeLegacyOptions(tempDir);
        Path file = tempDir.resolve("actinium-options.toml");
        String malformed = """
                [debug]
                enable_redirector_debug = true
                render_doc = true
                render_doc_path = "unterminated
                """;
        Files.writeString(file, malformed);

        var snapshot = ActiniumStartupDebugConfig.loadSnapshot(tempDir);
        assertFalse(snapshot.redirectorDebug());
        assertFalse(snapshot.redirectorLogSpam());
        assertFalse(snapshot.classDump());
        assertFalse(snapshot.enableLwjglDebug());
        assertFalse(snapshot.renderDoc());
        assertFalse(snapshot.renderDocVulkanLayer());
        assertEquals("", snapshot.renderDocPath());
        assertEquals(malformed, Files.readString(file));
    }

    private static void writeLegacyOptions(Path tempDir) throws Exception {
        String legacy = """
                {"debug":{"enable_lwjgl_debug":true}}
                """;
        Files.writeString(tempDir.resolve("actinium-options.json"), legacy);
        Files.writeString(tempDir.resolve("actinium-options.json5"), legacy);
    }
}
