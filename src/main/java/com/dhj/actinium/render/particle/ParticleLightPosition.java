package com.dhj.actinium.render.particle;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

/** An immutable position can be retained by world hooks across both movement and recursive draws. */
public final class ParticleLightPosition {
    private ParticleLightPosition() {}

    /** Match Vec3i's double constructor for negative coordinates and positions outside the build range. */
    public static BlockPos at(BlockPos previous, double x, double y, double z) {
        final int bx = MathHelper.floor(x);
        final int by = MathHelper.floor(y);
        final int bz = MathHelper.floor(z);
        return previous != null && bx == previous.getX() && by == previous.getY() && bz == previous.getZ()
            ? previous : new BlockPos(bx, by, bz);
    }
}
