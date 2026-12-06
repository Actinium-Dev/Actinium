package com.gtnewhorizons.angelica.glsm.debug;

import java.util.Objects;

/** Provides the DEBUG implementation after the host enables inventory collection. */
public final class RenderInventories {
    private static RenderInventoryFactory factory;

    private RenderInventories() {}

    /** Installs the factory during DEBUG initialization, before a renderer is created. */
    public static void install(RenderInventoryFactory value) {
        factory = Objects.requireNonNull(value);
    }

    /** Requires DEBUG initialization; callers must gate session creation with the GUI effective value. */
    public static RenderInventoryFactory factory() {
        return Objects.requireNonNull(factory, "Render inventory requires DEBUG initialization");
    }
}
