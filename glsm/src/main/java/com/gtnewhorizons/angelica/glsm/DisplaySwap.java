package com.gtnewhorizons.angelica.glsm;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Replaces one real window swap while retaining the host's event pump and resize handling. */
public final class DisplaySwap {
    private static BooleanSupplier pending;

    private DisplaySwap() {
    }

    /** Called on the render thread immediately around Minecraft.updateDisplay(). */
    public static void arm(BooleanSupplier swap) {
        if (pending != null) throw new IllegalStateException("A display swap is already pending");
        pending = Objects.requireNonNull(swap, "swap");
    }

    /** Clears an unused replacement if the host skipped or aborted its update call. */
    public static boolean cancel() {
        return take() != null;
    }

    /** Detaches the replacement before event processing can cause another display call. */
    static BooleanSupplier take() {
        BooleanSupplier swap = pending;
        pending = null;
        return swap;
    }
}
