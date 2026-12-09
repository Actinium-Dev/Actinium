package com.dhj.actinium.debug;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
