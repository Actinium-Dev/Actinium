package com.dhj.actinium.world;

import com.dhj.actinium.world.cloned.ClonedChunkSection;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class WorldSliceBlockDataTest {
    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    @Test
    void keepsBothCornersAndAdjacentBlocksAcrossANegativeSectionBoundary() {
        var box = new StructureBoundingBox(-18, 14, -2, 1, 33, 17);
        var states = new IBlockState[box.getXSize() * box.getYSize() * box.getZSize()];
        var low = section(-2, 0, -1);
        var high = section(0, 2, 1);
        var west = section(-2, 1, 0);
        var center = section(-1, 1, 0);
        when(low.getBlockState(14, 14, 14)).thenReturn(Blocks.STONE.getDefaultState());
        when(high.getBlockState(1, 1, 1)).thenReturn(Blocks.DIRT.getDefaultState());
        when(west.getBlockState(15, 4, 7)).thenReturn(Blocks.GLASS.getDefaultState());
        when(center.getBlockState(0, 4, 7)).thenReturn(Blocks.SAND.getDefaultState());

        WorldSlice.unpackBlockData(states, low, box);
        WorldSlice.unpackBlockData(states, high, box);
        WorldSlice.unpackBlockData(states, west, box);
        WorldSlice.unpackBlockData(states, center, box);

        assertSame(Blocks.STONE.getDefaultState(), states[WorldSlice.blockIndex(box, -18, 14, -2)]);
        assertSame(Blocks.DIRT.getDefaultState(), states[WorldSlice.blockIndex(box, 1, 33, 17)]);
        assertSame(Blocks.GLASS.getDefaultState(), states[WorldSlice.blockIndex(box, -17, 20, 7)]);
        assertSame(Blocks.SAND.getDefaultState(), states[WorldSlice.blockIndex(box, -16, 20, 7)]);
        int bit = WorldSlice.getLocalBlockIndex(0, 4, 7);
        assertFalse(WorldSlice.isCenterAir(states, box, center.getPosition(), bit));
        when(center.getBlockState(0, 4, 7)).thenReturn(Blocks.AIR.getDefaultState());
        WorldSlice.unpackBlockData(states, center, box);
        assertTrue(WorldSlice.isCenterAir(states, box, center.getPosition(), bit));
        assertFalse(WorldSlice.isCenterAir(states, box, center.getPosition(), WorldSlice.getLocalBlockIndex(7, 4, 0)));
    }

    @Test
    void clipsBothEndsOfTheCenterSectionAndOverwritesReusedRows() {
        var box = new StructureBoundingBox(-2, -11, -2, 17, -6, 17);
        var states = new IBlockState[box.getXSize() * box.getYSize() * box.getZSize()];
        var center = section(0, -1, 0);
        when(center.getBlockState(1, 5, 2)).thenReturn(Blocks.STONE.getDefaultState(), Blocks.AIR.getDefaultState());
        when(center.getBlockState(14, 10, 3)).thenReturn(Blocks.GLASS.getDefaultState());

        WorldSlice.unpackBlockData(states, center, box);
        assertSame(Blocks.STONE.getDefaultState(), states[WorldSlice.blockIndex(box, 1, -11, 2)]);
        assertSame(Blocks.GLASS.getDefaultState(), states[WorldSlice.blockIndex(box, 14, -6, 3)]);

        WorldSlice.unpackBlockData(states, center, box);
        assertSame(Blocks.AIR.getDefaultState(), states[WorldSlice.blockIndex(box, 1, -11, 2)]);
        assertTrue(WorldSlice.isCenterAir(states, box, center.getPosition(), WorldSlice.getLocalBlockIndex(1, 5, 2)));
        assertFalse(WorldSlice.isCenterAir(states, box, center.getPosition(), WorldSlice.getLocalBlockIndex(1, 4, 2)));
        assertFalse(WorldSlice.isCenterAir(states, box, center.getPosition(), WorldSlice.getLocalBlockIndex(1, 11, 2)));
    }

    private static ClonedChunkSection section(int x, int y, int z) {
        var section = mock(ClonedChunkSection.class, withSettings().mockMaker(MockMakers.SUBCLASS).stubOnly());
        when(section.getPosition()).thenReturn(new SectionPos(x, y, z));
        return section;
    }
}
