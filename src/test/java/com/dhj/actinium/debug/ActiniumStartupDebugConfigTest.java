package com.dhj.actinium.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

class ActiniumStartupDebugConfigTest {
    @Test
    void normalArtifactKeepsStartupDiagnosticsDisabled() {
        assertFalse(ActiniumStartupDebugConfig.enableLwjglDebug());
        assertFalse(ActiniumStartupDebugConfig.enableRedirectorDebug());
        assertFalse(ActiniumStartupDebugConfig.enableRedirectorLogSpam());
        assertFalse(ActiniumStartupDebugConfig.enableClassDump());
    }
}
