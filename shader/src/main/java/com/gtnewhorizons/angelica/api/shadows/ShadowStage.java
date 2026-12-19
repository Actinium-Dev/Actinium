package com.gtnewhorizons.angelica.api.shadows;

/** Draw order relative to the shadow map's opaque depth copy. */
public enum ShadowStage {
    /** After entities and block entities, before the depth copy. */
    SOLID,
    /** After translucent terrain when the pack enables translucent shadows. */
    TRANSLUCENT
}
