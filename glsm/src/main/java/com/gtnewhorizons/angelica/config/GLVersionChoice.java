package com.gtnewhorizons.angelica.config;

/** Explicit ES requests use a separate configuration value outside the desktop version range. */
public enum GLVersionChoice {
    AUTO(0),
    GL33(33),
    GL40(40),
    GL41(41),
    GL42(42),
    GL43(43),
    GL44(44),
    GL45(45),
    GL46(46),
    GLES32(-2);

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final GLVersionChoice[] VALUES = values();

    private final int version;

    GLVersionChoice(int version) {
        this.version = version;
    }

    public int version() { return version; }

    public String label() {
        return this == GLES32 ? "OpenGL ES 3.2" : version / 10 + "." + version % 10;
    }

    public static GLVersionChoice of(int version, int ceiling) {
        if (version == GLES32.version) return GLES32;
        GLVersionChoice best = AUTO;
        for (final GLVersionChoice choice : VALUES) {
            if (choice.version > 0 && choice.version <= version && choice.version <= ceiling) best = choice;
        }
        return best;
    }
}
