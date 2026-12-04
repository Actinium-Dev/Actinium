package com.gtnewhorizons.angelica.glsm.hooks;

/** Notifies the active model scope during the ordinary render-thread lifecycle without initializing GL state. */
public final class ModelDrawInputs {
    /** Only the active model call subscribes, so ordinary state changes require no context lookup. */
    private static ModelDrawInputsInvalidator current;

    private ModelDrawInputs() {}

    /** Watches the active model scope until its cached draw inputs first change. */
    public static void watch(ModelDrawInputsInvalidator value) {
        current = value;
    }

    /** Detaches a scope only while it still owns the active subscription. */
    public static void unwatch(ModelDrawInputsInvalidator value) {
        if (current == value) current = null;
    }

    /** Disarms before notifying so subsequent changes skip the scope callback. */
    public static void invalidateCurrent() {
        final ModelDrawInputsInvalidator invalidator = current;
        current = null;
        if (invalidator != null) invalidator.invalidateModelDrawInputs();
    }
}
