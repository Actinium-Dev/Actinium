package com.dhj.actinium.render.terrain;

import com.dhj.actinium.compat.fluidlogged.FluidloggedCompat;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.world.cloned.ActiniumBlockAccess;
import com.gtnewhorizon.gtnhlib.compat.Mods;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.fluids.BlockFluidBase;

/** Removes covered source surfaces while preserving nearby connected openings. */
public final class HiddenFluidTops {
    public static final int SEARCH_RADIUS = 2;
    private static final int WIDTH = SEARCH_RADIUS * 2 + 1;
    private static final int BLOCKED = 0;
    private static final int COVERED = 1;
    private static final int OPEN = 2;
    private static final int[] STEP_X = {1, -1, 0, 0};
    private static final int[] STEP_Z = {0, 0, 1, -1};

    private HiddenFluidTops() {}

    /** Applies the terrain option only to the fluid surface selected by its density direction. */
    public static boolean shouldCull(IBlockAccess world, IBlockState state, BlockPos pos,
                                     EnumFacing side, int topOffset) {
        return side.getYOffset() == topOffset && world instanceof ActiniumBlockAccess
                && ActiniumRuntime.options().performance.useHiddenFluidCulling
                && isTopHidden(world, state, pos, topOffset);
    }

    /** Searches the captured horizontal neighbourhood without retaining world or state references. */
    public static boolean isTopHidden(IBlockAccess world, IBlockState state, BlockPos pos, int topOffset) {
        Block fluid = state.getBlock();
        if (!isFullLevel(state)) return false;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        IBlockState actual = world.getBlockState(pos);
        if (actual.isOpaqueCube() || !isSameFluid(fluid, fluidAt(world, pos, actual))) return false;
        cursor.setPos(pos.getX(), pos.getY() + topOffset, pos.getZ());
        if (!world.getBlockState(cursor).isOpaqueCube()) return false;

        int covered = 1 << (SEARCH_RADIUS + SEARCH_RADIUS * WIDTH);
        int checked = 0;
        int blocked = 0;
        int pending;
        while ((pending = covered & ~checked) != 0) {
            int cell = Integer.numberOfTrailingZeros(pending);
            checked |= 1 << cell;
            int cellX = cell % WIDTH;
            int cellZ = cell / WIDTH;
            for (int step = 0; step < STEP_X.length; step++) {
                int nextX = cellX + STEP_X[step];
                int nextZ = cellZ + STEP_Z[step];
                if (nextX < 0 || nextZ < 0 || nextX >= WIDTH || nextZ >= WIDTH) continue;
                int bit = 1 << (nextX + nextZ * WIDTH);
                if (((covered | blocked) & bit) != 0) continue;
                cursor.setPos(pos.getX() + nextX - SEARCH_RADIUS, pos.getY(), pos.getZ() + nextZ - SEARCH_RADIUS);
                int kind = classify(world, fluid, cursor, topOffset);
                if (kind == OPEN) return false;
                if (kind == COVERED) covered |= bit;
                else blocked |= bit;
            }
        }
        return true;
    }

    private static int classify(IBlockAccess world, Block fluid, BlockPos.MutableBlockPos cursor, int topOffset) {
        IBlockState state = world.getBlockState(cursor);
        if (state.isOpaqueCube()) return BLOCKED;
        state = fluidAt(world, cursor, state);
        if (!isSameFluid(fluid, state)) return OPEN;
        cursor.setY(cursor.getY() + topOffset);
        IBlockState cover = world.getBlockState(cursor);
        if (cover.isOpaqueCube()) return isFullLevel(state) ? COVERED : OPEN;
        if (isSameFluid(fluid, fluidAt(world, cursor, cover))) return BLOCKED;
        return OPEN;
    }

    private static IBlockState fluidAt(IBlockAccess world, BlockPos pos, IBlockState actual) {
        if (actual.getBlock() instanceof BlockLiquid || actual.getBlock() instanceof BlockFluidBase) return actual;
        if (world instanceof ActiniumBlockAccess access && Mods.FLUIDLOGGED_API) {
            return FluidloggedCompat.getStoredFluidOrReal(access, pos, actual);
        }
        return actual;
    }

    private static boolean isSameFluid(Block fluid, IBlockState other) {
        if (fluid instanceof BlockLiquid) {
            return other.getBlock() instanceof BlockLiquid && other.getMaterial() == fluid.getDefaultState().getMaterial();
        }
        return other.getBlock() == fluid;
    }

    private static boolean isFullLevel(IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof BlockLiquid) return state.getValue(BlockLiquid.LEVEL) == 0;
        return block instanceof BlockFluidBase fluid && state.getValue(BlockFluidBase.LEVEL) == fluid.getMaxRenderHeightMeta();
    }
}
