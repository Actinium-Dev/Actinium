package com.dhj.actinium.compat.aquaacrobatics;

import com.fuzs.aquaacrobatics.entity.player.IPlayerResizeable;
import net.minecraft.entity.Entity;

/** Aqua Acrobatics exposes the swimming flag separately from the pose used for crawling. */
public final class AquaAcrobaticsCompat {
    private AquaAcrobaticsCompat() {}

    public static boolean isSwimming(Entity player) {
        return player instanceof IPlayerResizeable swimmer && swimmer.isSwimming();
    }
}
