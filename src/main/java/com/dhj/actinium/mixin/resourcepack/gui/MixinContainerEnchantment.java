package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.mixinterface.EnchantmentScreenAccess;
import net.minecraft.client.gui.GuiEnchantment;
import net.minecraft.world.IWorldNameable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(GuiEnchantment.class)
public abstract class MixinContainerEnchantment implements EnchantmentScreenAccess {
    @Shadow @Final private IWorldNameable nameable;

    @Override
    public IWorldNameable actinium$getNameable() {
        return nameable;
    }
}
