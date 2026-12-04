package com.gtnewhorizons.angelica.rendering.tesr;

import net.minecraft.util.math.AxisAlignedBB;

/** A frame-local sample shared by entities projecting onto the same receiver block. */
public interface ShadowReceiver {
    /** Returns the receiver bounds, or null when vanilla would skip this block. */
    AxisAlignedBB bounds();

    /** Returns the neighbor-light index used with the world's current brightness table. */
    int light();
}
