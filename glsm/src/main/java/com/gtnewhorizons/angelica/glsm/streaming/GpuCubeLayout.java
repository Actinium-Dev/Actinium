package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import org.joml.Matrix4fc;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/** Defines compact inputs shared by compute expansion and vertex-storage cube draws. */
public final class GpuCubeLayout {
    /** Three affine rows, instance attributes, packed light and model scale. */
    public static final int PART_STRIDE = 80;
    /** Four vec4 records containing cube bounds and atlas-adjusted texture coordinates. */
    public static final int DESCRIPTOR_STRIDE = 64;
    /** Unsigned part and static cube descriptor indices. */
    public static final int REFERENCE_STRIDE = 8;
    /** Packed vanilla light coordinate within a part. */
    public static final int PART_LIGHT = 64;
    /** Model scale applied to the immutable cube bounds. */
    public static final int PART_SCALE = 68;
    /** Local node selected by a part whose affine rows are evaluated on the GPU. */
    public static final int PART_NODE = 72;
    /** One for a deferred node pose, zero for existing CPU affine rows. */
    public static final int PART_LOCAL_POSE = 76;

    private GpuCubeLayout() {}

    /** Encodes the reference byte offset and part base used by one shared-storage draw. */
    public static long token(long referenceOffset, int partBase) {
        return (long) partBase << 32 | Integer.toUnsignedLong(Math.toIntExact(referenceOffset));
    }

    /** Returns the first reference byte in the combined vertex/storage buffer. */
    public static long referenceOffset(long token) {
        return token & 0xFFFFFFFFL;
    }

    /** Returns the part index added by the shared-storage vertex program. */
    public static int partBase(long token) {
        return (int) (token >>> 32);
    }

    /** Writes an existing column-major pose without composing the individual cube transforms. */
    public static void writePart(long pointer, float[] matrix, int offset, int light, int color,
                                 int overlay, long ids, float scale) {
        InstancedAttribs.writeHead(pointer, matrix, offset, color, overlay, ids);
        writeLightAndScale(pointer, light, scale);
    }

    /** Writes the submitted affine pose directly without an intermediate matrix array. */
    public static void writePart(long pointer, Matrix4fc pose, int light, int color,
                                 int overlay, long ids, float scale) {
        memPutFloat(pointer, pose.m00());
        memPutFloat(pointer + 4, pose.m10());
        memPutFloat(pointer + 8, pose.m20());
        memPutFloat(pointer + 12, pose.m30());
        memPutFloat(pointer + 16, pose.m01());
        memPutFloat(pointer + 20, pose.m11());
        memPutFloat(pointer + 24, pose.m21());
        memPutFloat(pointer + 28, pose.m31());
        memPutFloat(pointer + 32, pose.m02());
        memPutFloat(pointer + 36, pose.m12());
        memPutFloat(pointer + 40, pose.m22());
        memPutFloat(pointer + 44, pose.m32());
        InstancedAttribs.writeTail(pointer, color, overlay, ids);
        writeLightAndScale(pointer, light, scale);
    }

    /** Writes dynamic attributes and a deferred pose reference without touching unused CPU rows. */
    public static void writeLocalPart(long pointer, int node, int light, int color,
                                      int overlay, long ids, float scale) {
        InstancedAttribs.writeTail(pointer, color, overlay, ids);
        writeLightAndScale(pointer, light, scale);
        memPutInt(pointer + PART_NODE, node);
        memPutInt(pointer + PART_LOCAL_POSE, 1);
    }

    private static void writeLightAndScale(long pointer, int light, float scale) {
        memPutInt(pointer + PART_LIGHT, light);
        memPutFloat(pointer + PART_SCALE, scale);
        memPutInt(pointer + PART_NODE, 0);
        memPutInt(pointer + PART_LOCAL_POSE, 0);
    }
}
