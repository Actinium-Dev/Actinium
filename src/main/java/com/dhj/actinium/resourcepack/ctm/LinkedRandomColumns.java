package com.dhj.actinium.resourcepack.ctm;

import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import javax.annotation.Nullable;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/** Column bases below a mesh section, captured before the worker receives its world slice. */
public final class LinkedRandomColumns {
    /** Exposes the section's captured bases through the meshing thread's block-access proxy. */
    public interface View {
        /** Returns the column data when the captured resource generation used linked random tiles. */
        @Nullable LinkedRandomColumns linkedColumns();
    }

    private final int sectionY;
    private final int[] bottoms = new int[256];

    private LinkedRandomColumns(int sectionY) {
        this.sectionY = sectionY;
    }

    public static LinkedRandomColumns capture(IBlockAccess world, SectionPos section, int minY) {
        int y = Math.max(section.minY(), minY);
        var columns = new LinkedRandomColumns(y);
        var cursor = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                cursor.setPos(section.minX() + x, y, section.minZ() + z);
                Block block = world.getBlockState(cursor).getBlock();
                columns.bottoms[z * 16 + x] = block == Blocks.AIR ? y : findBottom(world, cursor, block, minY);
            }
        }
        return columns;
    }

    public int bottomInSlice(IBlockAccess slice, BlockPos.MutableBlockPos cursor, Block block) {
        int bottom = findBottom(slice, cursor, block, sectionY);
        return bottom == sectionY ? bottoms[(cursor.getZ() & 15) * 16 + (cursor.getX() & 15)] : bottom;
    }

    public static int findBottom(IBlockAccess world, BlockPos.MutableBlockPos cursor, Block block, int minY) {
        int y = cursor.getY();
        while (y > minY) {
            cursor.setY(y - 1);
            if (world.getBlockState(cursor).getBlock() != block) break;
            y--;
        }
        return y;
    }

    /** Highest block whose base may change when a different block replaces the one at pos. */
    public static int affectedTop(IBlockAccess world, BlockPos pos, Block previous, Block replacement, int maxY) {
        int y = pos.getY();
        if (previous == replacement || y >= maxY) return y;
        var cursor = new BlockPos.MutableBlockPos(pos.getX(), y + 1, pos.getZ());
        Block above = world.getBlockState(cursor).getBlock();
        if (above == Blocks.AIR || above != previous && above != replacement) return y;
        do {
            y++;
            cursor.setY(y + 1);
        } while (y < maxY && world.getBlockState(cursor).getBlock() == above);
        return y;
    }
}
