package com.gtnewhorizons.angelica.debugger.capture;

import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.nio.file.Path;

/** Coordinates explicit capture requests with the host frame and device lifecycle. */
public interface FrameCapture extends AutoCloseable {
    /** Loads the selected capture tool before the host creates a graphics device. */
    void initialize(boolean enabled, String libraryPath, boolean vulkanLayer);
    /** Queues one capture; returns false while unavailable or already processing a request. */
    boolean request();
    /** Polls completed captures and issues a queued request at the render frame boundary. */
    void beginFrame(long frameId);
    /** Exposes tool availability and the latest capture result to the settings page. */
    ToolStatus status();
    /** Returns the latest completed capture, or null before completion. */
    Path latest();
    /** Stops accepting requests without unloading the process-owned capture library. */
    @Override void close();
}
