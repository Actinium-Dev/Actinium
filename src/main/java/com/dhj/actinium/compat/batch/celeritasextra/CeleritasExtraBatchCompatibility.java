package com.dhj.actinium.compat.batch.celeritasextra;

import com.gtnewhorizon.gtnhlib.compat.Mods;

/**
 * Evaluates frame LOD for each draw before immutable item geometry is selected.
 */
public final class CeleritasExtraBatchCompatibility {
    private static final boolean PRESENT = Mods.isModPresent("celeritasextra");

    private CeleritasExtraBatchCompatibility() {
    }

    /**
     * Distinguishes a frame LOD invocation from subsequent inventory and GUI draws.
     */
    public static boolean active() {
        return PRESENT && CeleritasExtraLod.active();
    }
}
