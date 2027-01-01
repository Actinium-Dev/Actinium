package net.coderbot.iris.uniforms;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.jetbrains.annotations.Nullable;

/** Modern brightness reads one light layer directly, even for slabs on a chunk boundary. */
final class LightSample {
    private LightSample() {}

    @Nullable
    static Chunk loadedChunk(World world, BlockPos pos) {
        return world.isValid(pos) ? world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4) : null;
    }

    static int sky(World world, @Nullable Chunk chunk, BlockPos pos) {
        if (!world.provider.hasSkyLight()) return 0;
        return chunk == null ? EnumSkyBlock.SKY.defaultLightValue : chunk.getLightFor(EnumSkyBlock.SKY, pos);
    }

    static int block(@Nullable Chunk chunk, BlockPos pos) {
        return chunk == null ? EnumSkyBlock.BLOCK.defaultLightValue : chunk.getLightFor(EnumSkyBlock.BLOCK, pos);
    }
}
