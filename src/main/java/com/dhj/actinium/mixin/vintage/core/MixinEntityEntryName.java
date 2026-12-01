package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.mixinterface.vintage.core.EntityNameTranslationAccess;
import com.dhj.actinium.render.entity.EntityNameTranslation;
import net.minecraftforge.fml.common.registry.EntityEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = EntityEntry.class, remap = false)
public abstract class MixinEntityEntryName implements EntityNameTranslationAccess {
    @Unique
    private final EntityNameTranslation actinium$nameTranslation = EntityNameTranslation.create();

    @Shadow
    public abstract String getName();

    @Override
    public String actinium$getTranslatedName() {
        return actinium$nameTranslation.get(getName());
    }
}
