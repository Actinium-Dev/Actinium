package com.dhj.actinium.client.world;

import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientVisibleChunksTest {
    @Test
    void repeatedRangesKeepExistingCoordinatesAndAvoidSetMutations() {
        final ClientVisibleChunks ranges = ClientVisibleChunks.create();
        final CountingSet visible = new CountingSet();
        visible.add(new ChunkPos(100, 100));
        ranges.refresh(visible, -2, 3, 2);
        assertRange(visible, -2, 3, 2);
        final Set<ChunkPos> expected = new HashSet<>(visible);
        final ChunkPos first = visible.iterator().next();
        visible.resetCounts();

        ranges.refresh(visible, -2, 3, 2);

        assertEquals(expected, visible);
        assertSame(first, visible.iterator().next());
        assertEquals(0, visible.clears);
        assertEquals(0, visible.adds);
    }

    @Test
    void movementInsideANegativeChunkReusesTheRangeAndCrossingItsBoundaryRebuilds() {
        final ClientVisibleChunks ranges = ClientVisibleChunks.create();
        final CountingSet visible = new CountingSet();
        ranges.refresh(visible, chunk(-0.1D), chunk(-16.1D), 1);
        final Set<ChunkPos> expected = new HashSet<>(visible);
        visible.resetCounts();

        ranges.refresh(visible, chunk(-15.9D), chunk(-31.9D), 1);

        assertEquals(expected, visible);
        assertEquals(0, visible.clears);
        assertEquals(0, visible.adds);

        ranges.refresh(visible, chunk(-16.0D - 0.1D), chunk(-31.9D), 1);

        assertEquals(1, visible.clears);
        assertRange(visible, chunk(-16.0D - 0.1D), chunk(-31.9D), 1);
        assertFalse(expected.equals(visible));
    }

    @Test
    void distanceChangesAndReturningToAPreviousCenterRebuildTheCurrentSet() {
        final ClientVisibleChunks ranges = ClientVisibleChunks.create();
        final CountingSet visible = new CountingSet();
        ranges.refresh(visible, 0, 0, 0);
        assertEquals(Set.of(new ChunkPos(0, 0)), visible);

        ranges.refresh(visible, 0, 0, 3);
        assertRange(visible, 0, 0, 3);
        ranges.refresh(visible, 2, -1, 3);
        assertRange(visible, 2, -1, 3);
        ranges.refresh(visible, 0, 0, 1);
        assertRange(visible, 0, 0, 1);

        visible.resetCounts();
        ranges.refresh(visible, 0, 0, 0);
        assertEquals(Set.of(new ChunkPos(0, 0)), visible);
        assertEquals(1, visible.clears);
    }

    @Test
    void activeRetentionRunsForChangedRangesAndIsSkippedForTheSameRange() {
        final ClientVisibleChunks ranges = ClientVisibleChunks.create();
        final CountingSet visible = new CountingSet();
        final CountingSet active = new CountingSet();
        active.add(new ChunkPos(100, 100));
        ranges.refresh(visible, -1, 2, 2);
        assertTrue(ranges.retainActiveChunks(active, visible));
        assertTrue(active.isEmpty());
        assertEquals(1, active.retains);

        active.add(new ChunkPos(-1, 2));
        active.resetCounts();
        ranges.refresh(visible, -1, 2, 2);
        final Set<ChunkPos> unchanged = new HashSet<>(active);
        assertFalse(ranges.retainActiveChunks(active, visible));
        assertEquals(unchanged, active);
        assertEquals(0, active.retains);

        active.addAll(visible);
        final Set<ChunkPos> expected = new HashSet<>(active);
        ranges.refresh(visible, 1, 2, 1);
        final boolean removed = expected.retainAll(visible);

        assertEquals(removed, ranges.retainActiveChunks(active, visible));
        assertEquals(expected, active);
        assertEquals(1, active.retains);

        active.resetCounts();
        ranges.refresh(visible, 1, 2, 4);
        assertFalse(ranges.retainActiveChunks(active, visible));
        assertEquals(expected, active);
        assertEquals(1, active.retains);
    }

    private static int chunk(double position) {
        return MathHelper.floor(position / 16.0D);
    }

    private static void assertRange(Set<ChunkPos> visible, int x, int z, int distance) {
        assertEquals((2 * distance + 1) * (2 * distance + 1), visible.size());
        assertTrue(visible.stream().allMatch(pos -> Math.abs(pos.x - x) <= distance && Math.abs(pos.z - z) <= distance));
    }

    private static final class CountingSet extends LinkedHashSet<ChunkPos> {
        private int clears;
        private int adds;
        private int retains;

        @Override
        public void clear() {
            clears++;
            super.clear();
        }

        @Override
        public boolean add(ChunkPos position) {
            adds++;
            return super.add(position);
        }

        @Override
        public boolean retainAll(Collection<?> retained) {
            retains++;
            return super.retainAll(retained);
        }

        private void resetCounts() {
            clears = adds = retains = 0;
        }
    }
}
