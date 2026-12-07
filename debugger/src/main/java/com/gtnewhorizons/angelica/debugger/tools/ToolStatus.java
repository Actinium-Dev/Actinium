package com.gtnewhorizons.angelica.debugger.tools;

/** Reports initialization results without probing unselected native libraries. */
public record ToolStatus(State state, String detail) {
    public enum State { DISABLED, ACTIVE, UNAVAILABLE, FAILED }
}
