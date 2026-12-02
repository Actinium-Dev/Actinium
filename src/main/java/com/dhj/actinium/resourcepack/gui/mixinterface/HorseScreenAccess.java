package com.dhj.actinium.resourcepack.gui.mixinterface;

import net.minecraft.entity.passive.AbstractHorse;

/** Exposes the horse supplied by the open-window packet, including mounted inventory opens. */
public interface HorseScreenAccess {
    /** Returns the entity whose equipment is displayed by this screen. */
    AbstractHorse actinium$getHorse();
}
