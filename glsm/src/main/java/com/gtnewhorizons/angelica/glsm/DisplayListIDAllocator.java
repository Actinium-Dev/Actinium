package com.gtnewhorizons.angelica.glsm;

/*
 * Ported from Mesa's util_idalloc (src/util/u_idalloc.c).
 *
 * Original copyright and license:
 *
 * Copyright 2017 Valve Corporation
 * All Rights Reserved.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a
 * copy of this software and associated documentation files (the
 * "Software"), to deal in the Software without restriction, including
 * without limitation the rights to use, copy, modify, merge, publish,
 * distribute, sub license, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to
 * the following conditions:
 *
 * The above copyright notice and this permission notice (including the
 * next paragraph) shall be included in all copies or substantial portions
 * of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS
 * OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
 * MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NON-INFRINGEMENT.
 * IN NO EVENT SHALL THE AUTHORS AND/OR ITS SUPPLIERS BE LIABLE FOR
 * ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
 * TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 *
 * Original author: Samuel Pitoiset <samuel.pitoiset@gmail.com>
 */

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;

import it.unimi.dsi.fastutil.ints.Int2IntAVLTreeMap;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntSortedMap;

/** Tracks allocated positive display list names as disjoint, non-adjacent intervals. */
public class DisplayListIDAllocator {
    private final Int2IntAVLTreeMap allocated = new Int2IntAVLTreeMap();

    /** Allocates consecutive names, or returns zero if no sufficiently large range is free. */
    public synchronized int allocRange(int count) {
        if (count <= 0) throw new IllegalArgumentException("count must be > 0");

        long base = 1;
        for (var iterator = FastutilIterators.fastIterator(allocated); iterator.hasNext(); ) {
            Int2IntMap.Entry range = iterator.next();
            if (base + count <= range.getIntKey()) break;
            base = (long) range.getIntValue() + 1;
        }
        final long last = base + count - 1;
        if (last > Integer.MAX_VALUE) return 0;

        addRange((int) base, (int) last);
        return (int) base;
    }

    /** Retains a name installed by compilation, including names already allocated by glGenLists. */
    public synchronized void reserve(int id) {
        if (id > 0 && !isAllocated(id)) addRange(id, id);
    }

    private void addRange(int base, int last) {
        final Int2IntSortedMap before = allocated.headMap(base);
        if (!before.isEmpty() && before.get(before.lastIntKey()) == base - 1) {
            base = before.lastIntKey();
        }
        if (last < Integer.MAX_VALUE && allocated.containsKey(last + 1)) last = allocated.remove(last + 1);
        allocated.put(base, last);
    }

    /** Releases a positive name for reuse. */
    public void free(int id) {
        freeRange(id, 1);
    }

    /** Releases allocated names in the requested range up to the largest positive ID. */
    public synchronized void freeRange(int base, int count) {
        if (base <= 0 || count <= 0) return;
        final int last = (int) Math.min((long) base + count - 1, Integer.MAX_VALUE);

        final Int2IntSortedMap before = allocated.headMap(base);
        if (!before.isEmpty()) {
            final int previousBase = before.lastIntKey();
            final int previousLast = before.get(previousBase);
            if (previousLast >= base) {
                allocated.put(previousBase, base - 1);
                if (previousLast > last) {
                    allocated.put(last + 1, previousLast);
                    return;
                }
            }
        }

        final Int2IntSortedMap remaining = allocated.tailMap(base);
        while (!remaining.isEmpty()) {
            final int rangeBase = remaining.firstIntKey();
            if (rangeBase > last) break;
            final int rangeLast = allocated.remove(rangeBase);
            if (rangeLast > last) {
                allocated.put(last + 1, rangeLast);
                return;
            }
        }
    }

    /** Reports whether a positive name is reserved or part of a generated range. */
    public synchronized boolean isAllocated(int id) {
        if (id <= 0) return false;
        if (allocated.containsKey(id)) return true;
        final Int2IntSortedMap before = allocated.headMap(id);
        return !before.isEmpty() && before.get(before.lastIntKey()) >= id;
    }
}
