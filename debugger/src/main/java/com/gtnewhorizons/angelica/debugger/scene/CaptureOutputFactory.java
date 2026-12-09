package com.gtnewhorizons.angelica.debugger.scene;

import java.io.IOException;

/** Creates a destination only after a manually requested frame starts. */
@FunctionalInterface
public interface CaptureOutputFactory {
    CaptureOutput open(String sessionId) throws IOException;
}
