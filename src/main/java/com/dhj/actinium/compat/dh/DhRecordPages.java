package com.dhj.actinium.compat.dh;

import com.google.common.collect.Range;
import com.google.common.collect.RangeSet;
import com.google.common.collect.TreeRangeSet;
import com.seibel.distanthorizons.core.pos.DhSectionPos;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;

/** Render-thread storage for DH quads. Each four-texel record starts at a valid base vertex. */
final class DhRecordPages {
    static final int WIDTH = 1024;
    private static final int PAGE_TEXELS = WIDTH * 1024;

    record Slice(int texture, int firstTexel, int texels) {}

    private final Map<Integer, Page> pages = new LinkedHashMap<>();
    private final IntUnaryOperator createTexture;
    private final IntConsumer deleteTexture;
    private long usedTexels;
    private long capacityTexels;

    DhRecordPages(IntUnaryOperator createTexture, IntConsumer deleteTexture) {
        this.createTexture = createTexture;
        this.deleteTexture = deleteTexture;
    }

    Slice allocate(int texels, long sectionPos) {
        if (texels <= 0 || (texels & 3) != 0) throw new IllegalArgumentException("Invalid DH record size " + texels);
        Page selected = null;
        int start = 0;
        int closest = Integer.MAX_VALUE;
        if (texels <= PAGE_TEXELS) {
            for (Page page : pages.values()) {
                if (page.capacity > PAGE_TEXELS || page.free.isEmpty()) continue;
                int distance = page.distance(sectionPos);
                if (distance >= closest) continue;
                for (Range<Integer> gap : page.free.asRanges()) {
                    if (gap.upperEndpoint() - gap.lowerEndpoint() < texels) continue;
                    selected = page;
                    start = gap.lowerEndpoint();
                    closest = distance;
                    break;
                }
            }
        }
        if (selected == null) {
            int rows = (Math.max(PAGE_TEXELS, texels) - 1) / WIDTH + 1;
            int capacity = Math.multiplyExact(rows, WIDTH);
            int texture = createTexture.applyAsInt(rows);
            selected = new Page(texture, capacity, sectionPos);
            pages.put(texture, selected);
            capacityTexels += capacity;
        }
        selected.free.remove(Range.closedOpen(start, start + texels));
        usedTexels += texels;
        return new Slice(selected.texture, start, texels);
    }

    void release(Slice slice) {
        Page page = pages.get(slice.texture);
        Range<Integer> range = Range.closedOpen(slice.firstTexel, slice.firstTexel + slice.texels);
        if (page == null || !page.free.complement().encloses(range)) {
            throw new IllegalStateException("DH record range already released " + slice);
        }
        page.free.add(range);
        usedTexels -= slice.texels;
        if (page.free.encloses(Range.closedOpen(0, page.capacity))) {
            pages.remove(slice.texture);
            capacityTexels -= page.capacity;
            deleteTexture.accept(slice.texture);
        }
    }

    int pageCount() { return pages.size(); }
    long usedTexels() { return usedTexels; }
    long capacityTexels() { return capacityTexels; }

    private static final class Page {
        final int texture;
        final int capacity;
        final long origin;
        final RangeSet<Integer> free = TreeRangeSet.create();

        Page(int texture, int capacity, long origin) {
            this.texture = texture;
            this.capacity = capacity;
            this.origin = origin;
            free.add(Range.closedOpen(0, capacity));
        }

        int distance(long pos) {
            // Section coordinates use different scales at different detail levels.
            if (DhSectionPos.getDetailLevel(origin) != DhSectionPos.getDetailLevel(pos)) return Integer.MAX_VALUE - 1;
            return Math.abs(DhSectionPos.getX(origin) - DhSectionPos.getX(pos))
                + Math.abs(DhSectionPos.getZ(origin) - DhSectionPos.getZ(pos));
        }
    }
}
