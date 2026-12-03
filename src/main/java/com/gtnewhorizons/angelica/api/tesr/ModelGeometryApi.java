package com.gtnewhorizons.angelica.api.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.ModelGeometryProviderImpl;

/** Supplies the model registration and submission interface shared by every rendering backend. */
public final class ModelGeometryApi {
    private static final ModelGeometryProvider PROVIDER = new ModelGeometryProviderImpl();

    private ModelGeometryApi() {}

    /** Returns the render-thread provider that owns handles created through the public API. */
    public static ModelGeometryProvider provider() {
        return PROVIDER;
    }
}
