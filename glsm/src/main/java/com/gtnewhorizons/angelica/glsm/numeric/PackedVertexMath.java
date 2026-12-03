package com.gtnewhorizons.angelica.glsm.numeric;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Preserves byte quantization shared by the scalar and SIMD vertex writers. */
public final class PackedVertexMath {
    private PackedVertexMath() {}

    /** Multiplies ABGR channels using the existing rounded UNORM8 rule. */
    public static int multiplyColor(int a, int b) {
        if (a == -1) return b;
        if (b == -1) return a;
        return multiplyChannel(a, b, 0) | multiplyChannel(a, b, 8)
            | multiplyChannel(a, b, 16) | multiplyChannel(a, b, 24);
    }

    private static int multiplyChannel(int a, int b, int shift) {
        final int t = ((a >>> shift) & 255) * ((b >>> shift) & 255) + 128;
        return (((t + (t >> 8)) >> 8) & 255) << shift;
    }

    /** Applies the same JOML direction and normalization sequence before byte truncation. */
    public static int transformNormal(int normal, Matrix4fc pose, Vector3f scratch) {
        scratch.set((byte) normal / 127f, (byte) (normal >> 8) / 127f, (byte) (normal >> 16) / 127f)
            .mulDirection(pose).normalize();
        return ((byte) (scratch.x * 127)) & 255
            | (((byte) (scratch.y * 127)) & 255) << 8
            | (((byte) (scratch.z * 127)) & 255) << 16;
    }
}
