package com.dhj.actinium.world.biome;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeColorHelper;

/** Live block access has no snapshot lifetime. Only the cursor and world-independent noise are reusable. */
public final class BiomeColorSampler {
    private static final ThreadLocal<BiomeColorSampler> LOCAL = ThreadLocal.withInitial(BiomeColorSampler::new);
    private BlockPos.MutableBlockPos cursor;
    private int lastX, lastZ;
    private float lastNoise = Float.NaN;

    private BiomeColorSampler() {
    }

    public static int getColor(IBlockAccess world, BlockPos pos, BiomeColorHelper.ColorResolver resolver, int radius) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        BiomeColorSampler sampler = radius == 0 ? null : LOCAL.get();
        int color = sampler == null ? resolver.getColorAtPos(world.getBiome(pos), pos)
                : sampler.blend(world, resolver, x, y, z, radius);
        float intensity = BiomeColorNoise.intensity(resolver);
        if (intensity <= 0.0F) return color;
        if (sampler == null) sampler = LOCAL.get();
        return BiomeColorNoise.apply(color, intensity, sampler.noise(x, z));
    }

    private float noise(int x, int z) {
        if (x != lastX || z != lastZ || Float.isNaN(lastNoise)) {
            lastNoise = BiomeColorNoise.sample(x, z);
            lastX = x;
            lastZ = z;
        }
        return lastNoise;
    }

    private int blend(IBlockAccess world, BiomeColorHelper.ColorResolver resolver, int x, int y, int z, int radius) {
        // Nested color callbacks must not move the position still in use by their caller.
        BlockPos.MutableBlockPos at = cursor != null ? cursor : new BlockPos.MutableBlockPos();
        cursor = null;
        int red = 0, green = 0, blue = 0;
        try {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    at.setPos(x + dx, y, z + dz);
                    int color = resolver.getColorAtPos(world.getBiome(at), at);
                    red += color >> 16 & 255;
                    green += color >> 8 & 255;
                    blue += color & 255;
                }
            }
        } finally {
            cursor = at;
        }
        // Live queries divide once over the square, unlike the two rounded passes on a slice.
        int diameter = radius * 2 + 1;
        int count = diameter * diameter;
        return red / count << 16 | green / count << 8 | blue / count;
    }
}
