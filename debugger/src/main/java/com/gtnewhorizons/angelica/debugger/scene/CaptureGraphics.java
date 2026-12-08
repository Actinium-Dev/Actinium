package com.gtnewhorizons.angelica.debugger.scene;

import java.util.Map;

/** Observes selected graphics state and annotates operations using their recording identities. */
public interface CaptureGraphics {
    /** Copies available cached and driver state at a renderer checkpoint. */
    Map<String, ?> snapshot();
    /** Emits a marker for external frame captures; returns false when the current backend lacks support. */
    boolean mark(String label);
}
