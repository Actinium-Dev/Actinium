package com.gtnewhorizons.angelica.debugger.scene;

import java.util.Map;

/** Extracts selected state without exposing mutable backend or game objects to recording code. */
@FunctionalInterface
public interface CaptureStateSource {
    /** Copies available cached and driver state at a renderer checkpoint. */
    Map<String, ?> snapshot();
}
