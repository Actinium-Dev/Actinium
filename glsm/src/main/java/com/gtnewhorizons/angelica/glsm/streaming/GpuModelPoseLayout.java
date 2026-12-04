package com.gtnewhorizons.angelica.glsm.streaming;

import org.joml.Matrix4fc;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/** Packs model roots and local nodes without composing local matrices on the CPU. */
public final class GpuModelPoseLayout {
    /** One complete column-major root matrix. */
    public static final int ROOT_STRIDE = 64;
    /** Offset, scaled pivot, converted angles, and parent/root/rotation-order fields. */
    public static final int NODE_STRIDE = 64;
    /** One complete column-major GPU-computed matrix per node. */
    public static final int MATRIX_STRIDE = 64;
    /** The node flag selecting the renderWithRotation Y/X/Z rotation order. */
    public static final int SINGLE = 1;

    private GpuModelPoseLayout() {}

    /** Writes a root matrix that already contains the outer renderer's transforms. */
    public static void writeRoot(long pointer, Matrix4fc pose) {
        memPutFloat(pointer, pose.m00());
        memPutFloat(pointer + 4, pose.m01());
        memPutFloat(pointer + 8, pose.m02());
        memPutFloat(pointer + 12, pose.m03());
        memPutFloat(pointer + 16, pose.m10());
        memPutFloat(pointer + 20, pose.m11());
        memPutFloat(pointer + 24, pose.m12());
        memPutFloat(pointer + 28, pose.m13());
        memPutFloat(pointer + 32, pose.m20());
        memPutFloat(pointer + 36, pose.m21());
        memPutFloat(pointer + 40, pose.m22());
        memPutFloat(pointer + 44, pose.m23());
        memPutFloat(pointer + 48, pose.m30());
        memPutFloat(pointer + 52, pose.m31());
        memPutFloat(pointer + 56, pose.m32());
        memPutFloat(pointer + 60, pose.m33());
    }

    /** Writes converted radians and an already scaled pivot; a negative parent selects the root. */
    public static void writeNode(long pointer, float offsetX, float offsetY, float offsetZ,
                                 float pivotX, float pivotY, float pivotZ,
                                 float angleX, float angleY, float angleZ,
                                 int parent, int root, boolean single) {
        memPutFloat(pointer, offsetX);
        memPutFloat(pointer + 4, offsetY);
        memPutFloat(pointer + 8, offsetZ);
        memPutInt(pointer + 12, 0);
        memPutFloat(pointer + 16, pivotX);
        memPutFloat(pointer + 20, pivotY);
        memPutFloat(pointer + 24, pivotZ);
        memPutInt(pointer + 28, 0);
        memPutFloat(pointer + 32, angleX);
        memPutFloat(pointer + 36, angleY);
        memPutFloat(pointer + 40, angleZ);
        memPutInt(pointer + 44, 0);
        memPutInt(pointer + 48, parent);
        memPutInt(pointer + 52, root);
        memPutInt(pointer + 56, single ? SINGLE : 0);
        memPutInt(pointer + 60, 0);
    }
}
