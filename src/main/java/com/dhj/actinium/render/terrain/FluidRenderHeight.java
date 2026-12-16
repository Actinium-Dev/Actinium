package com.dhj.actinium.render.terrain;

import com.dhj.actinium.world.cloned.ActiniumBlockAccess;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.BlockFluidClassic;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps invalid saved fluid levels from producing NaN terrain vertices. */
public final class FluidRenderHeight {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/FluidRenderHeight");
    private static final Set<BlockFluidBase> REPORTED_FLUIDS = ConcurrentHashMap.newKeySet();

    private FluidRenderHeight() {}

    /** Uses an empty height for negative fluid amounts only in Actinium terrain snapshots. */
    public static float sanitize(BlockFluidBase fluid, IBlockAccess world, BlockPos pos, float height) {
        if (!(height < 0) || !(world instanceof ActiniumBlockAccess) || !(fluid instanceof BlockFluidClassic)) {
            return height;
        }
        IBlockState state = world.getBlockState(pos);
        if (state.getBlock() != fluid || fluid.getQuantaValue(world, pos) >= 0) {
            return height;
        }
        if (REPORTED_FLUIDS.add(fluid)) {
            LOGGER.warn("Invalid fluid level {} for {} at ({}, {}, {}); rendering with zero height. "
                            + "The saved block state is unchanged. Further warnings for this fluid are suppressed.",
                    state.getValue(BlockFluidBase.LEVEL), fluid.getRegistryName(), pos.getX(), pos.getY(), pos.getZ());
        }
        return 0;
    }
}
