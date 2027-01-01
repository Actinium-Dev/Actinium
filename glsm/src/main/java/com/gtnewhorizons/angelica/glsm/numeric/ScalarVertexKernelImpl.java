package com.gtnewhorizons.angelica.glsm.numeric;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Retains the fused scalar transform and output sequence for the base distribution. */
public final class ScalarVertexKernelImpl implements VertexKernel {
    @Override
    public void writeBatchVertices(ByteBuffer destination, int destinationOffset, int[] source, int vertexCount,
                                   Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                   Matrix4fc textureMatrix, boolean instance) {
        final ByteOrder order = destination.order();
        destination.order(ByteOrder.nativeOrder());
        int previousNormal = -1;
        int transformedNormal = 0;
        for (int vertex = 0, out = destinationOffset; vertex < vertexCount; vertex++, out += 36) {
            final int index = vertex * 8;
            scratch.set(Float.intBitsToFloat(source[index]), Float.intBitsToFloat(source[index + 1]),
                Float.intBitsToFloat(source[index + 2])).mulPosition(pose);
            destination.putFloat(out, scratch.x);
            destination.putFloat(out + 4, scratch.y);
            destination.putFloat(out + 8, scratch.z);
            destination.putInt(out + 12, PackedVertexMath.multiplyColor(source[index + 5], colorABGR));
            if (textureMatrix == null) {
                destination.putInt(out + 16, source[index + 3]);
                destination.putInt(out + 20, source[index + 4]);
            } else {
                final float u = Float.intBitsToFloat(source[index + 3]);
                final float v = Float.intBitsToFloat(source[index + 4]);
                destination.putFloat(out + 16, textureMatrix.m00() * u + textureMatrix.m10() * v + textureMatrix.m30());
                destination.putFloat(out + 20, textureMatrix.m01() * u + textureMatrix.m11() * v + textureMatrix.m31());
            }
            final int light = instance ? packedLight : source[index + 7];
            destination.putFloat(out + 24, (short) light);
            destination.putFloat(out + 28, (short) (light >>> 16));
            final int normal = source[index + 6] & 0xFFFFFF;
            if (normal != previousNormal) {
                transformedNormal = PackedVertexMath.transformNormal(normal, pose, scratch);
                previousNormal = normal;
            }
            destination.putInt(out + 32, transformedNormal);
        }
        destination.order(order);
    }
}
