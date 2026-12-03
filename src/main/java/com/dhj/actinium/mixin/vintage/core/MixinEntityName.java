package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.render.entity.EntityNames;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(Entity.class)
public abstract class MixinEntityName {
    /**
     * @author Actinium contributors
     * @reason Reuse registered-type translation keys during entity rendering.
     */
    @Overwrite
    public String getName() {
        return EntityNames.getName((Entity) (Object) this);
    }
}
