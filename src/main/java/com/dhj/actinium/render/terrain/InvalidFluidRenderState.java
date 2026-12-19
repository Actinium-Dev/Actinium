package com.dhj.actinium.render.terrain;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.BlockFluidClassic;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Rejects saved fluid levels that would make Forge's terrain height calculation produce NaN. */
public final class InvalidFluidRenderState {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/InvalidFluidRenderState");
    private static final Set<BlockFluidBase> REPORTED_FLUIDS = ConcurrentHashMap.newKeySet();

    private InvalidFluidRenderState() {}

    /** Checks the state before Actinium dispatches a block to either terrain renderer. */
    public static boolean shouldSkip(IBlockState state, IBlockAccess world, BlockPos pos) {
        if (!(state.getBlock() instanceof BlockFluidClassic fluid)
                || world.getBlockState(pos).getBlock() != fluid || fluid.getQuantaValue(world, pos) >= 0) {
            return false;
        }
        if (REPORTED_FLUIDS.add(fluid)) {
            LOGGER.warn("Invalid fluid level {} for {} at ({}, {}, {}); skipping terrain rendering. "
                            + "The saved block state is unchanged. Further warnings for this fluid are suppressed.",
                    state.getValue(BlockFluidBase.LEVEL), fluid.getRegistryName(), pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }
}
