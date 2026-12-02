package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.mixinterface.HorseScreenAccess;
import net.minecraft.client.gui.inventory.GuiScreenHorseInventory;
import net.minecraft.entity.passive.AbstractHorse;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(GuiScreenHorseInventory.class)
public abstract class MixinContainerHorse implements HorseScreenAccess {
    @Shadow @Final private AbstractHorse horseEntity;

    @Override
    public AbstractHorse actinium$getHorse() {
        return horseEntity;
    }
}
