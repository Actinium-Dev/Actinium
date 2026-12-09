package com.gtnewhorizons.angelica.debugger.scene;

import java.nio.file.Path;

/** Reports the last recording state, output destination and number of successfully written records. */
public record CaptureStatus(State state, Path file, long records, String detail) {
    public enum State { DISABLED, READY, ARMED, RECORDING, COMPLETE, FAILED }
}
