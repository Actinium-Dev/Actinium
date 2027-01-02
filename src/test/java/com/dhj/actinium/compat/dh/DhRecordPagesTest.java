package com.dhj.actinium.compat.dh;

import com.seibel.distanthorizons.core.pos.DhSectionPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DhRecordPagesTest {
    private final List<Integer> heights = new ArrayList<>();
    private final List<Integer> deleted = new ArrayList<>();
    private final DhRecordPages pages = new DhRecordPages(height -> {
        heights.add(height);
        return heights.size();
    }, deleted::add);

    @Test
    void packsAcrossRowsAndReusesAdjacentHolesWithoutMovingLiveRecords() {
        long pos = DhSectionPos.encode((byte) 8, -5, 0);
        var first = pages.allocate(12, pos);
        var second = pages.allocate(DhRecordPages.WIDTH, pos);
        var third = pages.allocate(4, pos);
        assertEquals(first.texels(), second.firstTexel());
        assertEquals(second.firstTexel() + second.texels(), third.firstTexel());

        pages.release(second);
        assertThrows(IllegalStateException.class, () -> pages.release(second));
        pages.release(first);
        var joined = pages.allocate(first.texels() + second.texels(), pos);
        assertEquals(third.texture(), joined.texture());
        assertEquals(third.firstTexel(), joined.firstTexel() + joined.texels());
        assertEquals(joined.texels() + third.texels(), pages.usedTexels());
        assertEquals(1, pages.pageCount());

        pages.release(joined);
        pages.release(third);
        assertEquals(List.of(first.texture()), deleted);
        assertEquals(0, pages.usedTexels());
        assertEquals(0, pages.capacityTexels());
    }

    @Test
    void prefersNearbySectionsAtTheSameLevelWithoutPartitioningSpace() {
        long west = DhSectionPos.encode((byte) 8, -20, 0);
        long east = DhSectionPos.encode((byte) 8, 20, 0);
        var left = pages.allocate(4, west);
        var fill = pages.allocate((int) pages.capacityTexels() - left.texels(), east);
        assertEquals(left.texture(), fill.texture());
        var right = pages.allocate(4, east);
        var fillRight = pages.allocate(fill.texels(), east);
        var coarse = pages.allocate(4, DhSectionPos.encode((byte) 9, 10, 0));
        pages.release(fill);
        pages.release(fillRight);

        assertEquals(right.texture(), pages.allocate(4, DhSectionPos.encode((byte) 8, 19, -1)).texture());
        assertEquals(left.texture(), pages.allocate(4, west).texture());
        assertEquals(coarse.texture(), pages.allocate(4, DhSectionPos.encode((byte) 9, 20, 0)).texture());
        assertEquals(3, pages.pageCount());
    }

    @Test
    void oversizedSectionsOwnWholeTexturesIncludingTheLastPartialRow() {
        long pos = DhSectionPos.encode((byte) 7, 0, 0);
        var small = pages.allocate(4, pos);
        int capacity = (int) pages.capacityTexels();
        var large = pages.allocate(capacity + 4, pos);
        assertEquals(heights.getFirst() + 1, heights.getLast());
        assertNotEquals(small.texture(), large.texture());
        pages.release(small);
        var next = pages.allocate(4, pos);
        assertNotEquals(large.texture(), next.texture());
        pages.release(large);
        assertEquals(capacity, pages.capacityTexels());
        assertEquals(List.of(small.texture(), large.texture()), deleted);
    }
}
