package net.coderbot.iris.debug.flight;

/**
 * Identifies whether a breadcrumb starts, finishes, or samples an operation.
 */
public enum GlFlightEventPhase {
    /** Starts an operation that should later have a matching {@link #END} event. */
    BEGIN(1),
    /** Finishes an operation previously marked with {@link #BEGIN}. */
    END(2),
    /** Samples state at a single point without opening an operation. */
    INSTANT(3);

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final GlFlightEventPhase[] VALUES = values();

    private final int code;

    GlFlightEventPhase(int code) {
        this.code = code;
    }

    int code() {
        return code;
    }

    static GlFlightEventPhase fromCode(int code) {
        for (GlFlightEventPhase phase : VALUES) {
            if (phase.code == code) {
                return phase;
            }
        }
        throw new IllegalArgumentException("Unknown GL flight event phase code: " + code);
    }
}
