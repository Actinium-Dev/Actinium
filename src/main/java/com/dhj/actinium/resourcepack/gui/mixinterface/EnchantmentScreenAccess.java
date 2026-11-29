package com.dhj.actinium.resourcepack.gui.mixinterface;

import net.minecraft.world.IWorldNameable;

/** Exposes the server-provided enchanting screen title to container rules. */
public interface EnchantmentScreenAccess {
    /** Returns the same nameable object used by the screen's foreground renderer. */
    IWorldNameable actinium$getNameable();
}
