package com.dhj.actinium.render.entity;

import net.minecraft.entity.Entity;

/** Supplies world queries while the scope owns their reusable storage. */
interface EntityLightSource {
    /** Selects the entity's world and reports a change from the preceding query. */
    boolean bind(Entity entity);

    /** Releases world and chunk references after the invocation. */
    void clear();

    /** Checks the vanilla column position at Y zero before querying eye height. */
    boolean isColumnLoaded(int x, int z);

    /** Samples packed light and optionally retains the located chunks for floating brightness. */
    int packedLight(int x, int y, int z, boolean retainLocation);

    /** Reports whether all required floating-light locations were retained. */
    boolean hasPackedLocation();

    /** Reads floating brightness from the retained chunks using current sky subtraction. */
    float brightnessFromPackedLocation(int x, int y, int z, int skySubtracted);

    /** Samples the original world brightness when no packed location is available. */
    float brightness(int x, int y, int z);

    /** Supplies the current day and weather subtraction for scoped brightness reuse. */
    int skySubtracted();

    /** Applies dynamic light after the raw world sample has been retained. */
    int mergeEntityLight(Entity entity, int packedLight);
}
