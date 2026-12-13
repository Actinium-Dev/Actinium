package com.dhj.actinium.world;

import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldHeightTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void vanillaChunkKeepsBothEndSectionsAndRejectsTheirOutsideNeighbors() {
        World world = new FixtureWorld();
        var height = WorldHeight.detect(world);
        var storage = new Chunk(world, 0, 0).getBlockStorageArray();
        storage[0] = new ExtendedBlockStorage(0, true);
        storage[15] = new ExtendedBlockStorage(240, true);

        assertEquals(new WorldHeight(0, 256), height);
        assertEquals(0, height.minSection());
        assertEquals(storage.length, height.maxSection());
        assertNull(height.section(storage, -1));
        assertSame(storage[0], height.section(storage, 0));
        assertSame(storage[15], height.section(storage, 15));
        assertNull(height.section(storage, 16));
    }

    @ParameterizedTest
    @CsvSource({
            "-64, 320, -4, 20",
            "-64, 256, -4, 16",
            "0, 512, 0, 32",
            "-17, 273, -2, 18",
            "32, 192, 2, 12"
    })
    void worldPredicateDeterminesBoundsIncludingPartialSections(int bottom, int top, int first, int end) {
        World world = new FixtureWorld() {
            @Override
            public boolean isOutsideBuildHeight(BlockPos pos) {
                return pos.getY() < bottom || pos.getY() >= top;
            }
        };

        var height = WorldHeight.detect(world);
        assertEquals(new WorldHeight(bottom, top), height);
        assertEquals(first, height.minSection());
        assertEquals(end, height.maxSection());
    }

    @Test
    void serverHeightSyncInvalidatesEitherCachedBoundary() {
        class SyncedWorld extends FixtureWorld {
            int min = 0;
            int max = 256;

            @Override
            public boolean isOutsideBuildHeight(BlockPos pos) {
                return pos.getY() < min || pos.getY() >= max;
            }
        }
        var world = new SyncedWorld();
        var probe = new BlockPos.MutableBlockPos();
        var initial = WorldHeight.detect(world);
        assertTrue(initial.matches(world, probe));
        world.min = -64;
        assertFalse(initial.matches(world, probe));
        var deeper = WorldHeight.detect(world);
        world.max = 320;
        assertFalse(deeper.matches(world, probe));
        assertTrue(WorldHeight.detect(world).matches(world, probe));
    }

    @Test
    void shiftedStorageKeepsUndergroundBlocksOutOfSurfaceMeshesEvenInVanillaDimensions() {
        var storage = new ExtendedBlockStorage[24];
        storage[0] = new ExtendedBlockStorage(-64, true);
        storage[4] = new ExtendedBlockStorage(0, true);
        storage[8] = new ExtendedBlockStorage(64, true);
        storage[23] = new ExtendedBlockStorage(304, true);

        var extended = new WorldHeight(-64, 320);
        assertSame(storage[0], extended.section(storage, -4));
        assertSame(storage[4], extended.section(storage, 0));
        assertSame(storage[8], extended.section(storage, 4));
        assertSame(storage[23], extended.section(storage, 19));
        assertNull(extended.section(storage, 8));

        var vanilla = WorldHeight.detect(new FixtureWorld());
        assertSame(storage[4], vanilla.section(storage, 0));
        assertSame(storage[8], vanilla.section(storage, 4));
        assertNull(vanilla.section(storage, -4));
        assertNull(vanilla.section(storage, 19));
    }

    @Test
    void reversedTailSupportsPacketAndLocallyCreatedSectionsInTheSameChunk() {
        var height = new WorldHeight(-64, 320);
        var storage = new ExtendedBlockStorage[24];
        storage[0] = new ExtendedBlockStorage(0, true);
        storage[19] = new ExtendedBlockStorage(304, true);
        // Packet decoding uses the slot base; local writes use the block's world base.
        storage[20] = new ExtendedBlockStorage(320, true);
        storage[23] = new ExtendedBlockStorage(-64, true);

        assertSame(storage[0], height.section(storage, 0));
        assertSame(storage[19], height.section(storage, 19));
        assertSame(storage[20], height.section(storage, -1));
        assertSame(storage[23], height.section(storage, -4));
        assertNull(height.section(storage, -2));
        assertNull(height.section(storage, 20));
    }

    @Test
    void missingSlotsInAShortArrayDoNotAliasOtherSections() {
        var height = new WorldHeight(-64, 320);
        var storage = new ExtendedBlockStorage[1];
        storage[0] = new ExtendedBlockStorage(0, true);
        assertNull(height.section(storage, -4));
        assertNull(height.section(storage, -1));
        assertNull(height.section(storage, 19));
    }

    private static class FixtureWorld extends World {
        FixtureWorld() {
            super(new SaveHandlerMP(),
                    new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "WorldHeight"),
                    new WorldProviderSurface(), new Profiler(), true);
            provider.setWorld(this);
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            throw new UnsupportedOperationException();
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            throw new UnsupportedOperationException();
        }
    }
}
