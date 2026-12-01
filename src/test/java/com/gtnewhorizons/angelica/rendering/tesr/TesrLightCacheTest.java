package com.gtnewhorizons.angelica.rendering.tesr;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;

class TesrLightCacheTest {

    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    @BeforeEach
    void resetCache() {
        TesrLightCache.clear();
    }

    @Test
    void reusesTheLookupWithinOneTickAndRepeatsItOnTheNext() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final BlockPos pos = new BlockPos(3, 64, 7);
        final int first = TesrLightCache.lookup(world, pos, 100L);
        world.packedLight++;

        assertEquals(first, TesrLightCache.lookup(world, pos, 100L));
        assertEquals(1, world.packedQueries);

        final int nextTick = TesrLightCache.lookup(world, pos, 101L);

        assertNotEquals(first, nextTick);
        assertEquals(world.packedLight, nextTick);
        assertEquals(2, world.packedQueries);
        assertEquals(nextTick, TesrLightCache.lookup(world, pos, 101L));
        assertEquals(2, world.packedQueries);
    }

    @Test
    void cachesEachPositionSeparately() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final BlockPos first = new BlockPos(1, 2, 3);
        final BlockPos second = new BlockPos(1, 2, 4);
        final int a = TesrLightCache.lookup(world, first, 5L);
        world.packedLight++;
        final int b = TesrLightCache.lookup(world, second, 5L);

        assertNotEquals(a, b);
        assertEquals(2, world.packedQueries);
        assertEquals(a, TesrLightCache.lookup(world, first, 5L));
        assertEquals(2, world.packedQueries);
    }

    @Test
    void samplesNonzeroMinimumLightDirectlyWithoutChangingTheCachedValue() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final BlockPos pos = new BlockPos(3, 64, 7);
        final int cached = TesrLightCache.lookup(world, pos, 5L);
        world.packedLight++;

        assertEquals(world.packedLight, TesrLightCache.get(world, pos, 7));
        assertEquals(7, world.lastMinimumLight);
        assertEquals(world.packedLight, TesrLightCache.get(world, pos, 9));
        assertEquals(9, world.lastMinimumLight);
        assertEquals(3, world.packedQueries);
        assertEquals(cached, TesrLightCache.lookup(world, pos, 5L));
        assertEquals(3, world.packedQueries);
    }

    @Test
    void invalidatesPackedLightWhenTheWorldChangesWithinTheSameTick() {
        final SamplingWorld firstWorld = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final SamplingWorld secondWorld = new SamplingWorld(Blocks.DIRT.getDefaultState(), 7);
        secondWorld.packedLight++;
        final BlockPos pos = new BlockPos(3, 64, 7);
        final int first = TesrLightCache.lookup(firstWorld, pos, 5L);

        assertNotEquals(first, TesrLightCache.lookup(secondWorld, pos, 5L));
        assertEquals(1, firstWorld.packedQueries);
        assertEquals(1, secondWorld.packedQueries);
        assertEquals(first, TesrLightCache.lookup(firstWorld, pos, 5L));
        assertEquals(2, firstWorld.packedQueries);
    }

    @Test
    void sharesReceiverVisibilityBoundsAndLightWithinOneFrame() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final BlockPos first = new BlockPos(7, 66, -9);
        final MutableBlockPos second = new MutableBlockPos(first);
        final ShadowReceiver sample = TesrLightCache.getShadowReceiver(world, first);

        assertSame(sample, TesrLightCache.getShadowReceiver(world, second));
        assertEquals(Block.FULL_BLOCK_AABB, sample.bounds());
        assertEquals(world.light, sample.light());
        assertEquals(1, world.stateQueries);
        assertEquals(1, world.lightQueries);
        assertEquals(first.down(), world.lastStatePosition);
    }

    @Test
    void storesReceiverSamplesByCoordinatesWhenTheIteratorMoves() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final MutableBlockPos iterator = new MutableBlockPos(7, 66, -9);
        final ShadowReceiver first = TesrLightCache.getShadowReceiver(world, iterator);
        final int firstLight = first.light();
        final BlockPos firstPosition = iterator.toImmutable();

        iterator.setPos(8, 66, -9);
        world.light = 7;
        assertEquals(world.light, TesrLightCache.getShadowReceiver(world, iterator).light());
        assertSame(first, TesrLightCache.getShadowReceiver(world, firstPosition));
        assertEquals(firstLight, first.light());
        assertEquals(2, world.stateQueries);
        assertEquals(2, world.lightQueries);
    }

    @Test
    void refreshesReceiverSamplesOnTheNextFrameAndPreservesPackedLight() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final BlockPos pos = new BlockPos(7, 66, -9);
        TesrLightCache.getShadowReceiver(world, pos);
        final int firstPacked = TesrLightCache.lookup(world, pos, 5L);
        world.light = 7;
        TesrLightCache.beginFrame();

        assertEquals(world.light, TesrLightCache.getShadowReceiver(world, pos).light());
        assertEquals(2, world.stateQueries);
        assertEquals(2, world.lightQueries);
        assertEquals(firstPacked, TesrLightCache.lookup(world, pos, 5L));
        assertEquals(1, world.packedQueries);
        TesrLightCache.lookup(world, pos, 6L);
        TesrLightCache.getShadowReceiver(world, pos);
        assertEquals(2, world.stateQueries);
        assertEquals(2, world.lightQueries);
        assertEquals(2, world.packedQueries);
    }

    @Test
    void invalidatesReceiverSamplesWhenTheWorldChanges() {
        final SamplingWorld first = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final SamplingWorld second = new SamplingWorld(Blocks.DIRT.getDefaultState(), 7);
        final BlockPos pos = new BlockPos(7, 66, -9);
        TesrLightCache.getShadowReceiver(first, pos);

        assertEquals(second.light, TesrLightCache.getShadowReceiver(second, pos).light());
        assertEquals(1, second.stateQueries);
        assertEquals(1, second.lightQueries);
        assertEquals(first.light, TesrLightCache.getShadowReceiver(first, pos).light());
        assertEquals(2, first.stateQueries);
        assertEquals(2, first.lightQueries);
    }

    @Test
    void clearsReceiverSamplesAlongsideThePackedLightCache() {
        final SamplingWorld world = new SamplingWorld(Blocks.STONE.getDefaultState(), 12);
        final BlockPos pos = new BlockPos(7, 66, -9);
        TesrLightCache.getShadowReceiver(world, pos);
        TesrLightCache.lookup(world, pos, 5L);
        world.light = 7;
        TesrLightCache.clear();

        assertEquals(world.light, TesrLightCache.getShadowReceiver(world, pos).light());
        assertEquals(2, world.stateQueries);
        assertEquals(2, world.lightQueries);
        TesrLightCache.lookup(world, pos, 5L);
        assertEquals(2, world.packedQueries);
    }

    @Test
    void skipsInvisibleAndDimReceiversBeforeQueryingBounds() {
        final SamplingWorld invisible = new SamplingWorld(Blocks.AIR.getDefaultState(), 12);
        final BlockPos pos = new BlockPos(2, 64, 3);
        assertNull(TesrLightCache.getShadowReceiver(invisible, pos).bounds());
        assertEquals(0, invisible.lightQueries);

        final SamplingWorld dim = new SamplingWorld(Blocks.STONE.getDefaultState(), 3);
        assertNull(TesrLightCache.getShadowReceiver(dim, pos).bounds());
        assertEquals(1, dim.lightQueries);
        assertNull(TesrLightCache.getShadowReceiver(dim, pos).bounds());
        assertEquals(1, dim.lightQueries);

        final SamplingWorld nonFull = new SamplingWorld(Blocks.CARPET.getDefaultState(), 12);
        assertNull(TesrLightCache.getShadowReceiver(nonFull, pos).bounds());
    }

    private static final class SamplingWorld extends World {
        private IBlockState state;
        private int light;
        private int stateQueries;
        private BlockPos lastStatePosition;
        private int lightQueries;
        private int packedLight = 0xF000F0;
        private int packedQueries;
        private int lastMinimumLight;

        private SamplingWorld(IBlockState state, int light) {
            super(new SaveHandlerMP(),
                new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "TesrLightCacheTest"),
                new WorldProviderSurface(), new Profiler(), true);
            this.state = state;
            this.light = light;
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            stateQueries++;
            lastStatePosition = pos.toImmutable();
            return state;
        }

        @Override
        public int getLightFromNeighbors(BlockPos pos) {
            lightQueries++;
            return light;
        }

        @Override
        public int getCombinedLight(BlockPos pos, int minimumLight) {
            packedQueries++;
            lastMinimumLight = minimumLight;
            return packedLight;
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            return null;
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return true;
        }
    }
}
