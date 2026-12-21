package com.gtnewhorizons.angelica.glsm.streaming;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Runtime;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/** Encodes retained software-transform commands directly in the compute program's 96-byte format. */
public final class SoftwareVertexCommandLayout {
    /** One source/output header, affine pose, optional UV transform, color, and packed light. */
    public static final int STRIDE = 96;
    /** Selects a registered immutable source instead of the submitted dynamic vertex array. */
    public static final int STATIC = 1;
    /** Applies instance color and light instead of retaining the packed vertex attributes. */
    public static final int INSTANCE = 2;
    /** Enables the six retained UV transform coefficients. */
    public static final int TEXTURE = 4;
    /** Matches the runtime floating-point operations used by the software vertex writer. */
    public static final int FMA = 8;

    private SoftwareVertexCommandLayout() {}

    /** Writes a source handle or dynamic word offset and an output index relative to this encoded batch. */
    public static void write(long pointer, int source, int firstOutput, int vertices, boolean stored,
                             Matrix4fc pose, int color, int light, Matrix4fc texture, boolean instance) {
        memPutInt(pointer, source);
        memPutInt(pointer + 4, firstOutput);
        memPutInt(pointer + 8, vertices);
        memPutInt(pointer + 12, (stored ? STATIC : 0) | (instance ? INSTANCE : 0)
            | (texture != null ? TEXTURE : 0) | (Runtime.HAS_Math_fma ? FMA : 0));
        row(pointer + 16, pose.m00(), pose.m10(), pose.m20(), pose.m30());
        row(pointer + 32, pose.m01(), pose.m11(), pose.m21(), pose.m31());
        row(pointer + 48, pose.m02(), pose.m12(), pose.m22(), pose.m32());
        if (texture != null) {
            memPutFloat(pointer + 64, texture.m00());
            memPutFloat(pointer + 68, texture.m10());
            memPutFloat(pointer + 72, texture.m30());
            memPutFloat(pointer + 76, texture.m01());
            memPutFloat(pointer + 80, texture.m11());
            memPutFloat(pointer + 84, texture.m31());
        }
        memPutInt(pointer + 88, color);
        memPutInt(pointer + 92, light);
    }

    /** Restores affine coefficients only when a CPU geometry consumer needs the retained command. */
    public static Matrix4f readPose(long pointer, Matrix4f destination) {
        return destination.set(
            memGetFloat(pointer + 16), memGetFloat(pointer + 32), memGetFloat(pointer + 48), 0,
            memGetFloat(pointer + 20), memGetFloat(pointer + 36), memGetFloat(pointer + 52), 0,
            memGetFloat(pointer + 24), memGetFloat(pointer + 40), memGetFloat(pointer + 56), 0,
            memGetFloat(pointer + 28), memGetFloat(pointer + 44), memGetFloat(pointer + 60), 1);
    }

    /** Restores the UV transform used by the software path without retaining a second matrix representation. */
    public static Matrix4fc readTexture(long pointer, Matrix4f destination) {
        if ((memGetInt(pointer + 12) & TEXTURE) == 0) return null;
        return destination.set(memGetFloat(pointer + 64), memGetFloat(pointer + 76), 0, 0,
            memGetFloat(pointer + 68), memGetFloat(pointer + 80), 0, 0,
            0, 0, 1, 0, memGetFloat(pointer + 72), memGetFloat(pointer + 84), 0, 1);
    }

    private static void row(long pointer, float x, float y, float z, float w) {
        memPutFloat(pointer, x);
        memPutFloat(pointer + 4, y);
        memPutFloat(pointer + 8, z);
        memPutFloat(pointer + 12, w);
    }
}
