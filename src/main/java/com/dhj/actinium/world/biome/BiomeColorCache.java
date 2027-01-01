package com.dhj.actinium.world.biome;

import com.dhj.actinium.world.WorldSlice;
import dhj.embeddedt.embeddium.impl.util.position.PositionalSupplier;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeColorHelper;

import java.util.Arrays;

/** Only noise is planar. Biome callbacks receive the actual output height. */
public class BiomeColorCache extends dhj.embeddedt.embeddium.impl.biome.BiomeColorCache<Biome, BiomeColorHelper.ColorResolver> {
    private BlockPos.MutableBlockPos biomeCursor;
    private final long[] sampled = new long[(VOLUME_WIDTH * VOLUME_WIDTH + 63) >>> 6];
    private float[] noise;

    public BiomeColorCache(WorldSlice slice, int blendRadius) {
        this(slice::getBiome, blendRadius);
    }

    BiomeColorCache(PositionalSupplier<Biome> biomeData, int blendRadius) {
        super(biomeData, blendRadius, true);
    }

    @Override
    public void update(SectionPos origin) {
        super.update(origin);
        if (noise != null) Arrays.fill(sampled, 0L);
    }

    @Override
    protected int resolveColor(BiomeColorHelper.ColorResolver resolver, Biome biome, int x, int y, int z) {
        BlockPos.MutableBlockPos cursor = biomeCursor != null ? biomeCursor : new BlockPos.MutableBlockPos();
        biomeCursor = null;
        try {
            return resolver.getColorAtPos(biome, cursor.setPos(x, y, z));
        } finally {
            biomeCursor = cursor;
        }
    }

    @Override
    protected boolean shouldPostProcessColors(BiomeColorHelper.ColorResolver resolver) {
        return BiomeColorNoise.intensity(resolver) > 0.0F;
    }

    @Override
    protected int postProcessColor(BiomeColorHelper.ColorResolver resolver, int worldX, int worldY, int worldZ, int color) {
        float intensity = BiomeColorNoise.intensity(resolver);
        if (intensity <= 0.0F) return color;
        int column = columnIndex(worldX, worldZ);
        int word = column >>> 6;
        long bit = 1L << (column & 63);
        if ((sampled[word] & bit) == 0) {
            if (noise == null) noise = new float[VOLUME_WIDTH * VOLUME_WIDTH];
            noise[column] = BiomeColorNoise.sample(worldX, worldZ);
            sampled[word] |= bit;
        }
        return BiomeColorNoise.apply(color, intensity, noise[column]);
    }
}
