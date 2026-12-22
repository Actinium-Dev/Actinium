package com.dhj.actinium.compat.fluidlogged;

import com.gtnewhorizon.gtnhlib.compat.Mods;
import git.jbredwards.fluidlogged_api.api.block.IFluidloggable;
import git.jbredwards.fluidlogged_api.api.util.FluidState;
import git.jbredwards.fluidlogged_api.api.util.FluidloggedUtils;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import org.jetbrains.annotations.Nullable;
import com.dhj.actinium.world.cloned.ActiniumBlockAccess;
import com.dhj.actinium.render.terrain.compile.VintageChunkBuildContext;

public class FluidloggedCompat {
    public static final String MODID = "fluidlogged_api";
    public static final boolean IS_LOADED = Mods.FLUIDLOGGED_API;

    public static FluidState getEmptyFluidState() {
        return FluidState.EMPTY;
    }

    /** Resolves the live fluid state used by Fluidlogged API's viewpoint query. */
    public static IBlockState getFluidOrReal(IBlockAccess access, BlockPos pos) {
        return FluidloggedUtils.getFluidOrReal(access, pos);
    }

    /** Resolves the captured fluid for covered-surface checks without querying the live world. */
    public static IBlockState getStoredFluidOrReal(ActiniumBlockAccess access, BlockPos pos, IBlockState actual) {
        FluidState fluid = access.getFluidState(pos);
        return fluid == FluidState.EMPTY ? actual : fluid.getState();
    }

    /** Looks up the stored fluid's render block without invoking rendering hooks. */
    public static @Nullable Block getStoredFluidBlock(ActiniumBlockAccess blockAccess, int x, int y, int z) {
        FluidState fluid = blockAccess.getFluidState(x, y, z);
        return fluid == FluidState.EMPTY ? null : fluid.getBlock();
    }

    public static void renderFluidState(ActiniumBlockAccess blockAccess, BlockPos pos, IBlockState state, VintageChunkBuildContext context, BlockRendererDispatcher dispatcher) {
        FluidState fluidState = blockAccess.getFluidState(pos);
        if (fluidState != FluidState.EMPTY && (!(state.getBlock() instanceof IFluidloggable) || ((IFluidloggable)state.getBlock()).shouldFluidRender(blockAccess, pos, state, fluidState))) {
            IBlockState renderState = fluidState.getState().getActualState(blockAccess, pos);
            var block = renderState.getBlock();

            for (BlockRenderLayer layer : VintageChunkBuildContext.LAYERS) {
                if (block.canRenderInLayer(renderState, layer)) {
                    ForgeHooksClient.setRenderLayer(layer);
                    var buffer = context.getBufferForLayer(layer);
                    context.beginVanillaFluidRender(buffer, pos, renderState);
                    try {
                        dispatcher.renderBlock(renderState, pos, blockAccess, buffer);
                    } finally {
                        context.endVanillaRender(buffer);
                    }
                }
            }
        }
    }
}
