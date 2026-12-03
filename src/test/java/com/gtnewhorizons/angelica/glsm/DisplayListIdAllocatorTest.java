package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DisplayListIdAllocatorTest {
    @Test
    void adjacentReservationsMergeAndDeletionSplitsTheMergedRange() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        allocator.reserve(2);
        allocator.reserve(4);
        allocator.reserve(3);
        assertEquals(1, allocator.allocRange(1));
        assertEquals(5, allocator.allocRange(2));

        allocator.freeRange(3, 2);
        assertTrue(allocator.isAllocated(2));
        assertFalse(allocator.isAllocated(3));
        assertFalse(allocator.isAllocated(4));
        assertTrue(allocator.isAllocated(5));
        assertEquals(3, allocator.allocRange(2));
        assertEquals(7, allocator.allocRange(1));
    }

    @Test
    void deletionAcrossGapsPreservesTheSurvivingEnds() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        for (int id : new int[]{2, 3, 6, 7, 10, 11}) allocator.reserve(id);
        allocator.freeRange(3, 8);
        assertTrue(allocator.isAllocated(2));
        assertTrue(allocator.isAllocated(11));
        for (int id = 3; id <= 10; id++) assertFalse(allocator.isAllocated(id));
        assertEquals(3, allocator.allocRange(8));
        assertEquals(12, allocator.allocRange(2));
    }

    @Test
    void maximumNameCanBeMergedQueriedAndFreedWithoutOverflow() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        allocator.reserve(Integer.MAX_VALUE);
        allocator.reserve(Integer.MAX_VALUE - 2);
        allocator.reserve(Integer.MAX_VALUE - 1);
        assertTrue(allocator.isAllocated(Integer.MAX_VALUE));
        assertEquals(0, allocator.allocRange(Integer.MAX_VALUE));
        allocator.freeRange(Integer.MAX_VALUE - 1, Integer.MAX_VALUE);
        assertTrue(allocator.isAllocated(Integer.MAX_VALUE - 2));
        assertFalse(allocator.isAllocated(Integer.MAX_VALUE - 1));
        assertFalse(allocator.isAllocated(Integer.MAX_VALUE));
        assertEquals(1, allocator.allocRange(Integer.MAX_VALUE - 3));
        assertEquals(Integer.MAX_VALUE - 1, allocator.allocRange(2));
        assertEquals(0, allocator.allocRange(1));
    }

    @Test
    void invalidCountsFailAndNonPositiveNamesDoNotChangeAllocation() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        assertThrows(IllegalArgumentException.class, () -> allocator.allocRange(0));
        assertThrows(IllegalArgumentException.class, () -> allocator.allocRange(-1));
        allocator.reserve(0);
        allocator.reserve(-1);
        allocator.freeRange(0, Integer.MAX_VALUE);
        allocator.freeRange(1, 0);
        assertEquals(1, allocator.allocRange(1));
        assertFalse(allocator.isAllocated(-1));
    }

    @Test
    void explicitHighNameSplitsTheFreeRangeAndCanBeReusedAfterDeletion() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        final int high = 1 << 24;
        allocator.reserve(high);
        allocator.reserve(high);

        assertEquals(1, allocator.allocRange(high - 1));
        assertEquals(high + 1, allocator.allocRange(3));
        assertTrue(allocator.isAllocated(high));

        allocator.free(high);
        assertEquals(high, allocator.allocRange(1));
    }

    @Test
    void contiguousAllocationAndDeletionCanCrossTheUpstreamSegmentBoundary() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        final int boundary = 1 << 22;
        allocator.allocRange(boundary - 33);
        allocator.reserve(boundary + 32);

        assertEquals(boundary - 32, allocator.allocRange(64));
        allocator.freeRange(boundary - 1, 2);
        assertTrue(allocator.isAllocated(boundary - 2));
        assertTrue(allocator.isAllocated(boundary + 1));
        assertEquals(boundary - 1, allocator.allocRange(2));
    }

    @Test
    void deletionClampsAtTheLargestPositiveIdAndAllocationReportsExhaustion() {
        final DisplayListIDAllocator allocator = new DisplayListIDAllocator();
        allocator.reserve(Integer.MAX_VALUE);
        assertEquals(1, allocator.allocRange(Integer.MAX_VALUE - 1));
        assertEquals(0, allocator.allocRange(1));

        allocator.freeRange(Integer.MAX_VALUE - 1, 3);
        assertTrue(allocator.isAllocated(Integer.MAX_VALUE - 2));
        assertFalse(allocator.isAllocated(Integer.MAX_VALUE));
        assertFalse(allocator.isAllocated(0));
        assertEquals(Integer.MAX_VALUE - 1, allocator.allocRange(2));
    }
}
