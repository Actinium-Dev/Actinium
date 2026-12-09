package net.coderbot.iris.debug.flight;

/** Stable file codes for presentation queue and execution boundaries. */
enum GlFlightPresentationAction {
    QUEUED(0), STARTED(1), COMPLETED(2), SKIPPED(3), CANCELLED(4), FAILED(5);

    private final int code;

    GlFlightPresentationAction(int code) {
        this.code = code;
    }

    int code() {
        return code;
    }

    static GlFlightPresentationAction fromCode(long code) {
        for (GlFlightPresentationAction action : values()) {
            if (action.code == code) return action;
        }
        throw new IllegalArgumentException("Unknown presentation action: " + code);
    }
}
