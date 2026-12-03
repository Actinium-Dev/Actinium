/*
 * Copyright © 2020 LambdAurora <email@lambdaurora.dev>
 *
 * This file is part of SodiumDynamicLights.
 *
 * Licensed under the MIT License. For more information,
 * see the LICENSE file.
 */

package com.dhj.actinium.mixin.vintage.features.dynamiclights;

import com.dhj.actinium.render.entity.EntityLighting;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(Entity.class)
public abstract class MixinEntityBrightness {
    /** Reuses vanilla world samples before applying the current dynamic entity light. */
    @Overwrite
    public int getBrightnessForRender() {
        return EntityLighting.current().packedLight((Entity) (Object) this);
    }

    /** Shares the packed sample's located chunks with vanilla's floating brightness query. */
    @Overwrite
    public float getBrightness() {
        return EntityLighting.current().brightness((Entity) (Object) this);
    }
}
