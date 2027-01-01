package com.dhj.actinium.mixin.vintage.core.terrain;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeColorHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.world.biome.BiomeColorSampler;
import com.dhj.actinium.world.cloned.ActiniumBlockAccess;

@Mixin(value = BiomeColorHelper.class, priority = 1200)
public class MixinBiomeColorHelper {
    /**
     * @author embeddedt
     * @reason reduce allocation rate, use Sodium's biome cache, use configurable biome blending,
     *         and apply biome color position noise
     */
    @Overwrite
    private static int getColorAtPos(IBlockAccess blockAccess, BlockPos pos, BiomeColorHelper.ColorResolver colorResolver) {
        if (blockAccess instanceof ActiniumBlockAccess slice) {
            return slice.getBlockTint(pos, colorResolver);
        }
        return BiomeColorSampler.getColor(blockAccess, pos, colorResolver, ActiniumRuntime.options().quality.legacyBiomeBlendRadius);
    }
}
