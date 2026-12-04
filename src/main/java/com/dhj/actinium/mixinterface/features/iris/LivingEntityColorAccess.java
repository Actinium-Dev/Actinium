package com.dhj.actinium.mixinterface.features.iris;

import net.minecraft.entity.EntityLivingBase;

/** Exposes the renderer's color multiplier without boxing its primitive parameters or result. */
public interface LivingEntityColorAccess {
    /** Invokes the renderer override used by vanilla brightness setup. */
    int actinium$getColorMultiplier(EntityLivingBase entity, float brightness, float partialTicks);
}
