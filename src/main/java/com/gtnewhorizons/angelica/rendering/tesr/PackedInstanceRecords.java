package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.TemplateAtlasInstancedAttribs;
import org.joml.Matrix4fc;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Owns completed instance records while their existing groups collect draw ranges. */
final class PackedInstanceRecords {
    private ByteBuffer data;
    private long address;
    private int bytes;
    private int[] offsets = new int[64];
    private int[] lengths = new int[64];

    PackedInstanceRecords() {
        Arrays.fill(offsets, -1);
    }

    void addTemplate(int part, Matrix4fc pose, int light, int color, int overlay, long info) {
        addTemplate(part, pose, light, color, overlay, info, null);
    }

    void addTemplate(int part, Matrix4fc pose, int light, int color, int overlay, long info, EntityTextureAtlas.Slot slot) {
        final long ptr = reserve(part, slot == null ? InstancedAttribs.STRIDE : TemplateAtlasInstancedAttribs.STRIDE);
        memPutFloat(ptr, pose.m00());
        memPutFloat(ptr + 4, pose.m10());
        memPutFloat(ptr + 8, pose.m20());
        memPutFloat(ptr + 12, pose.m30());
        memPutFloat(ptr + 16, pose.m01());
        memPutFloat(ptr + 20, pose.m11());
        memPutFloat(ptr + 24, pose.m21());
        memPutFloat(ptr + 28, pose.m31());
        memPutFloat(ptr + 32, pose.m02());
        memPutFloat(ptr + 36, pose.m12());
        memPutFloat(ptr + 40, pose.m22());
        memPutFloat(ptr + 44, pose.m32());
        InstancedAttribs.writeTail(ptr, color, overlay, info);
        InstancedAttribs.writeLightmap(ptr + InstancedAttribs.OFFSET_LIGHTMAP, light);
        if (slot != null) TemplateAtlasInstancedAttribs.writeRect(ptr, slot.u, slot.v, slot.w, slot.h);
    }

    void addCubes(int part, CubeParams[] cubes, float scale, Matrix4fc pose, int light, int color,
                  int overlay, long info, EntityTextureAtlas.Slot slot) {
        long ptr = reserve(part, cubes.length * CubeInstancedAttribs.STRIDE);
        final EntityTextureAtlas.Slot region = slot != null ? slot : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
        for (CubeParams cube : cubes) {
            cube.writeRows(ptr, pose, scale);
            InstancedAttribs.writeTail(ptr, color, overlay, info);
            InstancedAttribs.writeLightmap(ptr + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, light);
            cube.writeTexture(ptr, region.u, region.v, region.w, region.h);
            ptr += CubeInstancedAttribs.STRIDE;
        }
    }

    private long reserve(int part, int length) {
        ensureParts(part + 1);
        final int required = Math.addExact(bytes, length);
        if (data == null || required > data.capacity()) {
            final int capacity = Math.max(required, data == null ? 4096 : Math.multiplyExact(data.capacity(), 2));
            data = data == null ? memAlloc(capacity) : memRealloc(data, capacity);
            address = memAddress(data);
        }
        offsets[part] = bytes;
        lengths[part] = length;
        final long ptr = address + bytes;
        bytes = required;
        return ptr;
    }

    void markColumns(int first, int count) {
        ensureParts(first + count);
        Arrays.fill(offsets, first, first + count, -1);
    }

    private void ensureParts(int count) {
        if (count <= offsets.length) return;
        final int previous = offsets.length;
        final int capacity = Math.max(count, previous * 2);
        offsets = Arrays.copyOf(offsets, capacity);
        Arrays.fill(offsets, previous, capacity, -1);
        lengths = Arrays.copyOf(lengths, capacity);
    }

    boolean contains(int part) {
        return offsets[part] >= 0;
    }

    int contiguousEnd(int first, int end) {
        int next = first + 1;
        int offset = offsets[first] + lengths[first];
        while (next < end && offsets[next] == offset) {
            offset += lengths[next++];
        }
        return next;
    }

    void copyTemplateHead(long destination, int part) {
        memCopy(address + offsets[part], destination, InstancedAttribs.STRIDE);
    }

    int copyTo(long dest, int first, int end) {
        final int offset = offsets[first];
        final int length = offsets[end - 1] + lengths[end - 1] - offset;
        memCopy(address + offset, dest, length);
        return length;
    }

    void clear() {
        bytes = 0;
    }

    int capacity() {
        return data == null ? 0 : data.capacity();
    }

    void delete() {
        memFree(data);
        data = null;
        address = 0;
        bytes = 0;
    }
}
