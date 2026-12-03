package com.dhj.actinium.mixinterface.features.iris;

import net.minecraft.entity.Entity;

/** Preserves the renderer's virtual texture lookup when entering a base-model material scope. */
public interface EntityTextureBinder {
    /** Calls the existing renderer method, including the renderer's texture selection override. */
    boolean actinium$bindEntityTexture(Entity entity);
}
