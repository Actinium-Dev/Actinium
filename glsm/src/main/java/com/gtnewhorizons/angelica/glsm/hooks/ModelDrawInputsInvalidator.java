package com.gtnewhorizons.angelica.glsm.hooks;

/** Invalidates cached model draw inputs when their tracked GL state changes. */
public interface ModelDrawInputsInvalidator {
    /** Requires the next model part to select its material and instance inputs again. */
    void invalidateModelDrawInputs();
}
