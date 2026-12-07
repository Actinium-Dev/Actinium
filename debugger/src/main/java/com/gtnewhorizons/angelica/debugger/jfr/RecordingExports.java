package com.gtnewhorizons.angelica.debugger.jfr;

import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.time.Duration;

/** Applies recording choices and exports retained JFR data outside the render thread. */
public interface RecordingExports extends AutoCloseable {
    /** Applies changed recording settings once; disabling saves the retained history. */
    void configure(boolean enabled, long maximumBytes, Duration history);
    /** Retains the active JFR chunks for a diagnostic report, or returns null while inactive. */
    JvmRecording.Snapshot snapshot();
    /** Saves a snapshot without stopping collection. */
    void export();
    /** Reports initialization or export failure to the DEBUG page. */
    ToolStatus status();
    /** Saves the final recording and waits for accepted exports. */
    @Override void close();
}
