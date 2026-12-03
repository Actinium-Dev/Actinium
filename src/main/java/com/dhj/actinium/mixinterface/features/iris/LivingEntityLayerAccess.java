package com.dhj.actinium.mixinterface.features.iris;

import net.minecraft.client.model.ModelBase;
import net.minecraft.entity.EntityLivingBase;

/** Supplies the model and primitive brightness operations needed to replay an entity layer. */
public interface LivingEntityLayerAccess {
    /** Returns the model whose animation state surrounds the layer. */
    ModelBase actinium$getMainModel();

    /** Reports whether this draw belongs to the outline pass. */
    boolean actinium$isRenderOutline();

    /** Applies the same brightness state as the original renderer. */
    boolean actinium$setBrightness(EntityLivingBase entity, float partialTicks, boolean combineTextures);

    /** Restores renderer brightness after the layer. */
    void actinium$unsetBrightness();
}
