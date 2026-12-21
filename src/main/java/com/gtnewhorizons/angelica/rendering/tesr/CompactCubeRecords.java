package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Retains the final shared-part format for ordinary stream submissions. */
final class CompactCubeRecords {
    private ByteBuffer data;
    private long address;
    private int[] descriptors = new int[64];
    private int used;
    private ModelPoseBatch localPoses;
    private final Matrix4f scratch = new Matrix4f();

    CompactCubeRecords() {
        Arrays.fill(descriptors, -1);
    }

    void add(int part, int descriptor, Matrix4fc pose, float scale, int light, int color, int overlay, long ids) {
        reserve(part);
        GpuCubeLayout.writePart(address + (long) part * GpuCubeLayout.PART_STRIDE,
            pose, light, color, overlay, ids, scale);
        descriptors[part] = descriptor;
        used = Math.max(used, part + 1);
    }

    void addLocal(int part, int descriptor, ModelPoseBatch poses, int node, float scale,
                  int light, int color, int overlay, long ids) {
        reserve(part);
        localPoses = poses;
        GpuCubeLayout.writeLocalPart(address + (long) part * GpuCubeLayout.PART_STRIDE,
            node, light, color, overlay, ids, scale);
        descriptors[part] = descriptor;
        used = Math.max(used, part + 1);
    }

    ModelPoseBatch poseSource() {
        return localPoses;
    }

    private void reserve(int part) {
        ensureParts(part + 1);
        final int required = (part + 1) * GpuCubeLayout.PART_STRIDE;
        if (data == null || data.capacity() < required) {
            final int capacity = Math.max(required, data == null ? 4096 : data.capacity() * 2);
            data = data == null ? memAlloc(capacity) : memRealloc(data, capacity);
            address = memAddress(data);
        }
    }

    void markColumns(int first, int count) {
        ensureParts(first + count);
        Arrays.fill(descriptors, first, first + count, -1);
        used = Math.max(used, first + count);
    }

    private void ensureParts(int count) {
        if (count <= descriptors.length) return;
        final int previous = descriptors.length;
        descriptors = Arrays.copyOf(descriptors, Math.max(count, previous * 2));
        Arrays.fill(descriptors, previous, descriptors.length, -1);
    }

    boolean contains(int part) {
        return part < used && descriptors[part] >= 0;
    }

    int descriptor(int part) {
        return descriptors[part];
    }

    void copyPart(long target, int part) {
        memCopy(address + (long) part * GpuCubeLayout.PART_STRIDE, target, GpuCubeLayout.PART_STRIDE);
    }

    long writeCubes(long target, int part, CubeParams[] cubes, EntityTextureAtlas.Slot slot) {
        final long source = address + (long) part * GpuCubeLayout.PART_STRIDE;
        if (memGetInt(source + 76) != 0) {
            localPoses.pose(memGetInt(source + 72), scratch);
        } else scratch.identity()
            .m00(memGetFloat(source)).m10(memGetFloat(source + 4))
            .m20(memGetFloat(source + 8)).m30(memGetFloat(source + 12))
            .m01(memGetFloat(source + 16)).m11(memGetFloat(source + 20))
            .m21(memGetFloat(source + 24)).m31(memGetFloat(source + 28))
            .m02(memGetFloat(source + 32)).m12(memGetFloat(source + 36))
            .m22(memGetFloat(source + 40)).m32(memGetFloat(source + 44));
        final float scale = memGetFloat(source + GpuCubeLayout.PART_SCALE);
        final int light = memGetInt(source + GpuCubeLayout.PART_LIGHT);
        final EntityTextureAtlas.Slot region = slot != null ? slot : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
        for (CubeParams cube : cubes) {
            cube.writeRows(target, scratch, scale);
            memCopy(source + InstancedAttribs.OFFSET_COLOR, target + InstancedAttribs.OFFSET_COLOR, 16);
            InstancedAttribs.writeLightmap(target + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, light);
            cube.writeTexture(target, region.u, region.v, region.w, region.h);
            target += CubeInstancedAttribs.STRIDE;
        }
        return target;
    }

    int capacity() {
        return (data == null ? 0 : data.capacity()) + descriptors.length * Integer.BYTES;
    }

    void clear() {
        Arrays.fill(descriptors, 0, used, -1);
        used = 0;
        localPoses = null;
    }

    void delete() {
        memFree(data);
        data = null;
        address = 0;
        clear();
    }
}
