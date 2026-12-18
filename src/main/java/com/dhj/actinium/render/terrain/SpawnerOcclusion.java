package com.dhj.actinium.render.terrain;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.function.Predicate;

final class SpawnerOcclusion {
    private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
    private final Predicate<BlockPos> opaque;

    SpawnerOcclusion(Predicate<BlockPos> opaque) {
        this.opaque = opaque;
    }

    boolean hidden(BlockPos pos, double cameraX, double cameraY, double cameraZ) {
        double dx = cameraX - pos.getX() - 0.5;
        double dy = cameraY - pos.getY() - 0.5;
        double dz = cameraZ - pos.getZ() - 0.5;
        double distance = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        // At a fixed fraction along every sight line, the entire cage projects to a shrinking cube.
        for (int step = 1; step <= distance - 1; step++) {
            double fraction = step / distance;
            if (covered(pos.getX() + 0.5 + dx * fraction, pos.getY() + 0.5 + dy * fraction,
                    pos.getZ() + 0.5 + dz * fraction, (1 - fraction) * 0.5)) {
                return true;
            }
        }
        return false;
    }

    private boolean covered(double x, double y, double z, double radius) {
        int maxX = MathHelper.floor(x + radius);
        int maxY = MathHelper.floor(y + radius);
        int maxZ = MathHelper.floor(z + radius);
        for (int bx = MathHelper.floor(x - radius); bx <= maxX; bx++) {
            for (int by = MathHelper.floor(y - radius); by <= maxY; by++) {
                for (int bz = MathHelper.floor(z - radius); bz <= maxZ; bz++) {
                    if (!opaque.test(probe.setPos(bx, by, bz))) return false;
                }
            }
        }
        return true;
    }
}
