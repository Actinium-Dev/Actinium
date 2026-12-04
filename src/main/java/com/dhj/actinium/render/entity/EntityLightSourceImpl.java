package com.dhj.actinium.render.entity;

import com.dhj.actinium.render.dynamiclights.DynamicLights;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import java.util.Arrays;

/** Locates the vanilla center or five neighboring light samples once per scoped position. */
final class EntityLightSourceImpl implements EntityLightSource {
    /** Reuses coordinates for every world and chunk API call. */
    private final MutableBlockPos position = new MutableBlockPos();
    /** Keeps the located center or five neighbors until floating brightness is requested. */
    private final Chunk[] chunks = new Chunk[5];
    /** Holds only the current scope's world. */
    private World world;
    /** Limits reference clearing to populated locations. */
    private int chunkCount;
    /** Selects vanilla's center or neighbor sampling rule. */
    private boolean neighborBrightness;
    /** Excludes world-boundary locations whose float rules differ from packed light. */
    private boolean packedLocation;

    @Override
    public boolean bind(Entity entity) {
        final World selected = entity.world;
        if (selected == world) return false;
        clearChunks();
        world = selected;
        return true;
    }

    @Override
    public void clear() {
        clearChunks();
        world = null;
    }

    private void clearChunks() {
        if (chunkCount != 0) Arrays.fill(chunks, 0, chunkCount, null);
        chunkCount = 0;
        packedLocation = false;
    }

    @Override
    public boolean isColumnLoaded(int x, int z) {
        return world.isBlockLoaded(position.setPos(x, 0, z));
    }

    @Override
    public int packedLight(int x, int y, int z, boolean retainLocation) {
        position.setPos(x, y, z);
        if (!retainLocation || !world.isValid(position)) {
            clearChunks();
            return world.getCombinedLight(position, 0);
        }

        final Chunk center = world.getChunk(position);
        neighborBrightness = center.getBlockState(position).useNeighborBrightness();
        final int count = neighborBrightness ? 5 : 1;
        if (chunkCount > count) Arrays.fill(chunks, count, chunkCount, null);
        chunkCount = count;
        packedLocation = true;
        final boolean sky = world.provider.hasSkyLight();
        if (!neighborBrightness) {
            chunks[0] = center;
            return (sky ? center.getLightFor(EnumSkyBlock.SKY, position) : 0) << 20
                | center.getLightFor(EnumSkyBlock.BLOCK, position) << 4;
        }
        int skyLight = Integer.MIN_VALUE;
        int blockLight = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            setNeighbor(position, x, y, z, i);
            final Chunk chunk;
            final int sampledSky;
            final int sampledBlock;
            final boolean sameChunk = (position.getX() >> 4) == center.x && (position.getZ() >> 4) == center.z;
            if (world.isValid(position) && (sameChunk || world.isBlockLoaded(position))) {
                chunk = sameChunk ? center : world.getChunk(position);
                sampledSky = sky ? chunk.getLightFor(EnumSkyBlock.SKY, position) : 0;
                sampledBlock = chunk.getLightFor(EnumSkyBlock.BLOCK, position);
            } else {
                chunk = null;
                packedLocation = false;
                sampledSky = sky ? world.getLightFor(EnumSkyBlock.SKY, position) : 0;
                sampledBlock = world.getLightFor(EnumSkyBlock.BLOCK, position);
            }
            chunks[i] = chunk;
            skyLight = Math.max(skyLight, sampledSky);
            blockLight = Math.max(blockLight, sampledBlock);
        }
        return skyLight << 20 | blockLight << 4;
    }

    @Override
    public boolean hasPackedLocation() {
        return packedLocation;
    }

    @Override
    public float brightnessFromPackedLocation(int x, int y, int z, int skySubtracted) {
        if (!neighborBrightness) {
            return world.provider.getLightBrightnessTable()[
                chunks[0].getLightSubtracted(position.setPos(x, y, z), skySubtracted)];
        }
        int light = Integer.MIN_VALUE;
        for (int i = 0; i < chunkCount; i++) {
            setNeighbor(position, x, y, z, i);
            light = Math.max(light, chunks[i].getLightSubtracted(position, skySubtracted));
        }
        return world.provider.getLightBrightnessTable()[light];
    }

    @Override
    public float brightness(int x, int y, int z) {
        return world.getLightBrightness(position.setPos(x, y, z));
    }

    @Override
    public int skySubtracted() {
        return world.getSkylightSubtracted();
    }

    @Override
    public int mergeEntityLight(Entity entity, int packedLight) {
        return DynamicLights.entityBrightness(entity, packedLight);
    }

    private static void setNeighbor(MutableBlockPos position, int x, int y, int z, int index) {
        switch (index) {
            case 0 -> position.setPos(x, y + 1, z);
            case 1 -> position.setPos(x + 1, y, z);
            case 2 -> position.setPos(x - 1, y, z);
            case 3 -> position.setPos(x, y, z + 1);
            case 4 -> position.setPos(x, y, z - 1);
            default -> throw new IllegalArgumentException("Invalid entity light neighbor: " + index);
        }
    }
}
