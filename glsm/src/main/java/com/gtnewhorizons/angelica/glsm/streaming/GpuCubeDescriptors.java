package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Stores immutable cube descriptions once per geometry and atlas-region identity. */
public final class GpuCubeDescriptors {
    private final Reference2ObjectOpenHashMap<CubeParams[], Reference2IntOpenHashMap<Object>> entries = new Reference2ObjectOpenHashMap<>();
    private ByteBuffer data;
    private int count;
    private long revision;
    private CubeParams[] lastCubes;
    private Object lastRegion;
    private int lastIndex;
    private final IntArrayList freeStarts = new IntArrayList();
    private final IntArrayList freeLengths = new IntArrayList();
    private final IntArrayList retiredStarts = new IntArrayList();
    private final IntArrayList retiredLengths = new IntArrayList();

    /** Reuses the geometry's registered range while its original immutable atlas slot remains active. */
    public int register(CubeParams[] cubes, Object regionKey, float u, float v, float w, float h) {
        if (lastCubes == cubes && lastRegion == regionKey) return lastIndex;
        Reference2IntOpenHashMap<Object> regions = entries.get(cubes);
        if (regions == null) {
            regions = new Reference2IntOpenHashMap<>();
            regions.defaultReturnValue(-1);
            entries.put(cubes, regions);
        }
        int index = regions.getInt(regionKey);
        if (index < 0) {
            index = reserve(cubes.length);
            final int required = Math.multiplyExact(count, GpuCubeLayout.DESCRIPTOR_STRIDE);
            if (data == null || required > data.capacity()) {
                final int capacity = Math.max(required, data == null ? 4096 : data.capacity() * 2);
                data = data == null ? memAlloc(capacity) : memRealloc(data, capacity);
            }
            data.limit(data.capacity());
            for (int cubeIndex = 0; cubeIndex < cubes.length; cubeIndex++) {
                final CubeParams cube = cubes[cubeIndex];
                final int offset = (index + cubeIndex) * GpuCubeLayout.DESCRIPTOR_STRIDE;
                data.putFloat(offset, cube.minX()).putFloat(offset + 4, cube.minY()).putFloat(offset + 8, cube.minZ()).putFloat(offset + 12, 0);
                data.putFloat(offset + 16, cube.spanX()).putFloat(offset + 20, cube.spanY()).putFloat(offset + 24, cube.spanZ()).putFloat(offset + 28, 0);
                data.putFloat(offset + 32, u + cube.u0() * w).putFloat(offset + 36, v + cube.v0() * h)
                    .putFloat(offset + 40, cube.uScaleX() * w).putFloat(offset + 44, cube.vScaleY() * h);
                data.putFloat(offset + 48, cube.uScaleZ() * w).putFloat(offset + 52, cube.vScaleZ() * h)
                    .putFloat(offset + 56, 0).putFloat(offset + 60, 0);
            }
            data.position(0).limit(required);
            regions.put(regionKey, index);
            revision++;
        }
        lastCubes = cubes;
        lastRegion = regionKey;
        lastIndex = index;
        return index;
    }

    private int reserve(int length) {
        for (int i = 0; i < freeStarts.size(); i++) {
            final int available = freeLengths.getInt(i);
            if (available < length) continue;
            final int first = freeStarts.getInt(i);
            if (available == length) {
                freeStarts.removeInt(i);
                freeLengths.removeInt(i);
            } else {
                freeStarts.set(i, first + length);
                freeLengths.set(i, available - length);
            }
            return first;
        }
        final int first = count;
        count = Math.addExact(count, length);
        return first;
    }

    /** Removes one unused key while its bytes remain valid for already prepared submissions. */
    public void retire(CubeParams[] cubes, Object regionKey) {
        final Reference2IntOpenHashMap<Object> regions = entries.get(cubes);
        if (regions == null) return;
        final int index = regions.removeInt(regionKey);
        if (index < 0) return;
        if (regions.isEmpty()) entries.remove(cubes);
        retiredStarts.add(index);
        retiredLengths.add(cubes.length);
        if (lastCubes == cubes && lastRegion == regionKey) {
            lastCubes = null;
            lastRegion = null;
        }
    }

    /** Makes retired slots reusable after this frame's CPU preparation has completed. */
    public void collectRetired() {
        for (int i = 0; i < retiredStarts.size(); i++) {
            int first = retiredStarts.getInt(i);
            int length = retiredLengths.getInt(i);
            for (int free = 0; free < freeStarts.size();) {
                final int other = freeStarts.getInt(free);
                final int otherLength = freeLengths.getInt(free);
                if (other + otherLength == first || first + length == other) {
                    first = Math.min(first, other);
                    length += otherLength;
                    freeStarts.removeInt(free);
                    freeLengths.removeInt(free);
                    free = 0;
                } else {
                    free++;
                }
            }
            freeStarts.add(first);
            freeLengths.add(length);
        }
        retiredStarts.clear();
        retiredLengths.clear();
    }

    /** Returns the registered data, borrowed until a later registration or destruction. */
    public ByteBuffer buffer() {
        return data;
    }

    /** Identifies changes that require uploading the registered descriptions. */
    public long revision() {
        return revision;
    }

    /** Reports the number of static cube records currently registered. */
    public int count() {
        return count;
    }

    /** Reports the native scratch allocation retained by this table. */
    public int allocatedBytes() {
        return data == null ? 0 : data.capacity();
    }

    /** Releases retired geometry identities while keeping the reusable native allocation. */
    public void invalidate() {
        count = 0;
        revision++;
        entries.clear();
        lastCubes = null;
        lastRegion = null;
        freeStarts.clear();
        freeLengths.clear();
        retiredStarts.clear();
        retiredLengths.clear();
        if (data != null) data.position(0).limit(0);
    }

    /** Releases geometry references and their native description storage. */
    public void destroy() {
        invalidate();
        memFree(data);
        data = null;
    }
}
