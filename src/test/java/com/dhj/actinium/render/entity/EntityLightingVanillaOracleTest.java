package com.dhj.actinium.render.entity;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityLightingVanillaOracleTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void matchesTheOriginalEntityWorldAndChunkMethodsAndAvoidsRepeatedLocations() {
        for (boolean sky : new boolean[] {false, true}) {
            for (IBlockState state : new IBlockState[] {
                Blocks.AIR.getDefaultState(), Blocks.STONE_SLAB.getDefaultState()
            }) {
                final OracleWorld world = new OracleWorld(sky);
                final Probe entity = new Probe(world);
                entity.posX = -0.25D;
                entity.posY = 38.75D;
                entity.posZ = -16.25D;
                final BlockPos eye = eye(entity);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) world.load((eye.getX() >> 4) + dx, (eye.getZ() >> 4) + dz);
                }
                final EntityLighting lighting = new EntityLightingImpl(EntityLightSourceImpl::new);
                for (int variant = 0; variant < 12; variant++) {
                    world.put(eye, state, variant % 16, (variant * 7) % 16);
                    for (int i = 0; i < 5; i++) {
                        world.put(neighbor(eye, i), Blocks.AIR.getDefaultState(),
                            (variant + i * 3) % 16, (variant * 5 + i * 7) % 16);
                    }
                    world.setSkylightSubtracted(variant);
                    world.resetCounts();
                    final int expectedPacked = entity.getBrightnessForRender();
                    final float expectedBrightness = entity.getBrightness();
                    final int originalLocations = world.chunkQueries;
                    world.resetCounts();
                    final int scope = lighting.begin(entity);
                    try {
                        assertEquals(expectedPacked, lighting.packedLight(entity));
                        final int packedLocations = world.chunkQueries;
                        assertEquals(expectedBrightness, lighting.brightness(entity));
                        assertEquals(expectedBrightness, lighting.brightness(entity));
                        assertEquals(packedLocations, world.chunkQueries);
                        assertEquals(0, world.floatQueries);
                        assertTrue(packedLocations < originalLocations,
                            () -> "sky=" + sky + " neighbor=" + state.useNeighborBrightness());
                    } finally {
                        lighting.end(scope);
                    }
                }
            }
        }
    }

    @Test
    void neighboringSamplesReuseTheCenterChunkAndLocateOnlyCrossChunkNeighbors() {
        for (int coordinate : new int[]{8, 15}) {
            final OracleWorld world = new OracleWorld(true);
            final Probe entity = new Probe(world);
            entity.posX = coordinate + 0.5D;
            entity.posY = 40;
            entity.posZ = coordinate + 0.5D;
            final BlockPos eye = eye(entity);
            world.load(0, 0);
            world.load(1, 0);
            world.load(0, 1);
            world.put(eye, Blocks.STONE_SLAB.getDefaultState(), 5, 3);
            for (int i = 0; i < 5; i++) world.put(neighbor(eye, i), Blocks.AIR.getDefaultState(), i + 6, i + 2);
            final int expected = entity.getBrightnessForRender();
            final EntityLighting lighting = new EntityLightingImpl(EntityLightSourceImpl::new);
            final int scope = lighting.begin(entity);
            world.resetCounts();
            try {
                assertEquals(expected, lighting.packedLight(entity));
                final int locatedChunks = coordinate == 8 ? 1 : 3;
                assertEquals(locatedChunks, world.chunkQueries);
                assertEquals(locatedChunks, world.loadQueries);
            } finally {
                lighting.end(scope);
            }
        }
    }

    @Test
    void preservesTheCoveredNullSectionDifferenceBetweenPackedAndFloatingLight() {
        final OracleWorld world = new OracleWorld(true);
        final Probe entity = new Probe(world);
        entity.posX = 2.5D;
        entity.posY = 34.0D;
        entity.posZ = 3.5D;
        final BlockPos eye = eye(entity);
        final Chunk chunk = world.load(0, 0);
        chunk.getHeightMap()[(eye.getZ() & 15) << 4 | (eye.getX() & 15)] = 100;
        world.setSkylightSubtracted(3);
        final int expectedPacked = entity.getBrightnessForRender();
        final float expectedBrightness = entity.getBrightness();
        assertEquals(0, expectedPacked);
        assertNotEquals(world.provider.getLightBrightnessTable()[0], expectedBrightness);

        final EntityLighting lighting = new EntityLightingImpl(EntityLightSourceImpl::new);
        final int scope = lighting.begin(entity);
        try {
            assertEquals(expectedPacked, lighting.packedLight(entity));
            world.resetCounts();
            assertEquals(expectedBrightness, lighting.brightness(entity));
            assertEquals(0, world.chunkQueries);
            assertEquals(0, world.floatQueries);
        } finally {
            lighting.end(scope);
        }
    }

    @Test
    void keepsVanillaHeightWorldEdgeAndMissingNeighborRules() {
        final double[][] positions = {
            {0.5D, -4.0D, 0.5D}, {0.5D, 255.0D, 0.5D},
            {0.5D, 253.5D, 0.5D}, {29_999_999.5D, 40.0D, 0.5D},
            {-30_000_000.5D, 40.0D, 0.5D}, {15.5D, 40.0D, 0.5D}
        };
        for (double[] position : positions) {
            final OracleWorld world = new OracleWorld(true);
            final Probe entity = new Probe(world);
            entity.posX = position[0];
            entity.posY = position[1];
            entity.posZ = position[2];
            final BlockPos eye = eye(entity);
            world.load(eye.getX() >> 4, eye.getZ() >> 4);
            if (world.isValid(eye)) world.put(eye, Blocks.STONE_SLAB.getDefaultState(), 7, 4);
            world.setSkylightSubtracted(6);
            final int expectedPacked = entity.getBrightnessForRender();
            final float expectedBrightness = entity.getBrightness();
            final EntityLighting lighting = new EntityLightingImpl(EntityLightSourceImpl::new);
            final int scope = lighting.begin(entity);
            try {
                assertEquals(expectedPacked, lighting.packedLight(entity));
                assertEquals(expectedBrightness, lighting.brightness(entity));
            } finally {
                lighting.end(scope);
            }
        }
    }

    @Test
    void defersFloatingReadsAndObservesCurrentSkyAndNewInvocations() {
        final OracleWorld world = new OracleWorld(true);
        final Probe entity = new Probe(world);
        entity.posY = 40.0D;
        final BlockPos eye = eye(entity);
        world.put(eye, Blocks.AIR.getDefaultState(), 13, 2);
        final EntityLighting lighting = new EntityLightingImpl(EntityLightSourceImpl::new);
        int scope = lighting.begin(entity);
        try {
            lighting.packedLight(entity);
            world.setSkylightSubtracted(5);
            assertEquals(entity.getBrightness(), lighting.brightness(entity));
            world.setSkylightSubtracted(9);
            assertEquals(entity.getBrightness(), lighting.brightness(entity));
        } finally {
            lighting.end(scope);
        }
        world.put(eye, Blocks.AIR.getDefaultState(), 1, 11);
        scope = lighting.begin(entity);
        try {
            assertEquals(entity.getBrightnessForRender(), lighting.packedLight(entity));
            assertEquals(entity.getBrightness(), lighting.brightness(entity));
        } finally {
            lighting.end(scope);
        }
    }

    @Test
    void subclassPackedOverridesLeaveTheBaseFloatQueryIndependent() {
        final OracleWorld world = new OracleWorld(true);
        final Probe entity = new Probe(world) {
            @Override
            public int getBrightnessForRender() {
                return 0xE000D0;
            }
        };
        entity.posY = 40;
        world.put(eye(entity), Blocks.AIR.getDefaultState(), 7, 3);
        final EntityLighting lighting = new EntityLightingImpl(EntityLightSourceImpl::new);
        final int scope = lighting.begin(entity);
        try {
            final int override = entity.getBrightnessForRender();
            assertNotEquals(world.getCombinedLight(eye(entity), 0), override);
            world.resetCounts();
            assertEquals(entity.getBrightness(), lighting.brightness(entity));
            assertEquals(0, world.packedQueries);
            assertEquals(2, world.floatQueries);
        } finally {
            lighting.end(scope);
        }
    }

    private static BlockPos eye(Probe entity) {
        return new BlockPos(entity.posX, entity.posY + entity.getEyeHeight(), entity.posZ);
    }

    private static BlockPos neighbor(BlockPos position, int index) {
        return switch (index) {
            case 0 -> position.up();
            case 1 -> position.east();
            case 2 -> position.west();
            case 3 -> position.south();
            case 4 -> position.north();
            default -> throw new IllegalArgumentException("neighbor");
        };
    }

    private static final class OracleWorld extends World {
        final Map<Long, Chunk> chunks = new HashMap<>();
        final Map<Long, Chunk> missing = new HashMap<>();
        int chunkQueries, packedQueries, floatQueries, loadQueries;

        OracleWorld(boolean sky) {
            super(new SaveHandlerMP(), new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL,
                false, false, WorldType.DEFAULT), "EntityLightOracle"), new Provider(sky), new Profiler(), true);
            provider.setWorld(this);
            final float[] table = provider.getLightBrightnessTable();
            for (int i = 0; i < table.length; i++) table[i] = (i * i + 3.0F) / 256.0F;
        }

        Chunk load(int x, int z) {
            return chunks.computeIfAbsent(key(x, z), ignored -> new Chunk(this, x, z));
        }

        void put(BlockPos position, IBlockState state, int sky, int block) {
            final Chunk chunk = load(position.getX() >> 4, position.getZ() >> 4);
            final int section = position.getY() >> 4;
            ExtendedBlockStorage storage = chunk.getBlockStorageArray()[section];
            if (storage == null) {
                storage = new ExtendedBlockStorage(section << 4, provider.hasSkyLight());
                chunk.getBlockStorageArray()[section] = storage;
            }
            final int x = position.getX() & 15, y = position.getY() & 15, z = position.getZ() & 15;
            storage.set(x, y, z, state);
            if (provider.hasSkyLight()) storage.setSkyLight(x, y, z, sky);
            storage.setBlockLight(x, y, z, block);
        }

        void resetCounts() {
            chunkQueries = packedQueries = floatQueries = loadQueries = 0;
        }

        @Override
        public Chunk getChunk(int x, int z) {
            chunkQueries++;
            final long key = key(x, z);
            final Chunk loaded = chunks.get(key);
            return loaded != null ? loaded : missing.computeIfAbsent(key, ignored -> new EmptyChunk(this, x, z));
        }

        @Override
        public int getCombinedLight(BlockPos position, int minimum) {
            packedQueries++;
            return super.getCombinedLight(position, minimum);
        }

        @Override
        public float getLightBrightness(BlockPos position) {
            floatQueries++;
            return super.getLightBrightness(position);
        }

        @Override
        protected IChunkProvider createChunkProvider() { return null; }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            loadQueries++;
            return chunks.containsKey(key(x, z));
        }

        private static long key(int x, int z) {
            return (long) x << 32 ^ (z & 0xFFFFFFFFL);
        }
    }

    private static final class Provider extends WorldProviderSurface {
        private final boolean sky;

        Provider(boolean sky) { this.sky = sky; }

        @Override
        public boolean hasSkyLight() { return sky; }
    }

    private static class Probe extends Entity {
        Probe(World world) { super(world); }

        @Override
        public float getEyeHeight() { return 1.5F; }

        @Override
        protected void entityInit() { }

        @Override
        protected void readEntityFromNBT(NBTTagCompound tag) { }

        @Override
        protected void writeEntityToNBT(NBTTagCompound tag) { }
    }
}
