package com.gtnewhorizons.angelica.glsm.numeric;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;
import org.joml.Matrix4fc;
import org.joml.Runtime;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/** Keeps separate hot loops for continuous normals and producer-known cardinal reuse. */
final class VectorVertexKernelImpl implements VertexKernel {
    private static final VectorSpecies<Float> POSITION = FloatVector.SPECIES_128;
    private static final VectorSpecies<Float> UV = FloatVector.SPECIES_64;
    private static final VertexKernel SCALAR = new ScalarVertexKernelImpl();

    @Override
    public void writeBatchVertices(ByteBuffer destination, int destinationOffset, int[] source, int vertexCount,
                                   Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                   Matrix4fc textureMatrix, boolean instance) {
        SCALAR.writeBatchVertices(destination, destinationOffset, source, vertexCount, pose, scratch,
            colorABGR, packedLight, textureMatrix, instance);
    }

    @Override
    public void writeBatchVertices(NumericBuffer destinationView, int destinationOffset, int[] source, int vertexCount,
                                   Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                   Matrix4fc textureMatrix, boolean instance) {
        final ByteBuffer destination = destinationView.buffer();
        if (!destination.isDirect() || vertexCount < 4) {
            SCALAR.writeBatchVertices(destination, destinationOffset, source, vertexCount, pose, scratch,
                colorABGR, packedLight, textureMatrix, instance);
            return;
        }
        final MemorySegment output = destinationView.segment();
        long pointer = memAddress0(destination) + destinationOffset;
        final FloatVector c0 = xyz(pose.m00(), pose.m01(), pose.m02());
        final FloatVector c1 = xyz(pose.m10(), pose.m11(), pose.m12());
        final FloatVector c2 = xyz(pose.m20(), pose.m21(), pose.m22());
        final FloatVector c3 = xyz(pose.m30(), pose.m31(), pose.m32());
        final FloatVector uv0 = textureMatrix == null ? null : uv(textureMatrix.m00(), textureMatrix.m01());
        final FloatVector uv1 = textureMatrix == null ? null : uv(textureMatrix.m10(), textureMatrix.m11());
        final FloatVector uv3 = textureMatrix == null ? null : uv(textureMatrix.m30(), textureMatrix.m31());
        int previousNormal = -1;
        int transformedNormal = 0;
        for (int vertex = 0, out = destinationOffset; vertex < vertexCount; vertex++, out += 36, pointer += 36) {
            final int index = vertex * 8;
            final float x = Float.intBitsToFloat(source[index]);
            final float y = Float.intBitsToFloat(source[index + 1]);
            final float z = Float.intBitsToFloat(source[index + 2]);
            final FloatVector position = Runtime.HAS_Math_fma
                ? c0.fma(FloatVector.broadcast(POSITION, x),
                    c1.fma(FloatVector.broadcast(POSITION, y), c2.fma(FloatVector.broadcast(POSITION, z), c3)))
                : c0.mul(x).add(c1.mul(y).add(c2.mul(z).add(c3)));
            position.intoMemorySegment(output, out, ByteOrder.nativeOrder());
            memPutInt(pointer + 12, PackedVertexMath.multiplyColor(source[index + 5], colorABGR));
            if (textureMatrix == null) {
                memPutInt(pointer + 16, source[index + 3]);
                memPutInt(pointer + 20, source[index + 4]);
            } else {
                final float u = Float.intBitsToFloat(source[index + 3]);
                final float v = Float.intBitsToFloat(source[index + 4]);
                uv0.mul(u).add(uv1.mul(v)).add(uv3)
                    .intoMemorySegment(output, out + 16, ByteOrder.nativeOrder());
            }
            final int light = instance ? packedLight : source[index + 7];
            memPutFloat(pointer + 24, (short) light);
            memPutFloat(pointer + 28, (short) (light >>> 16));
            final int normal = source[index + 6] & 0xFFFFFF;
            if (normal != previousNormal) {
                transformedNormal = PackedVertexMath.transformNormal(normal, pose, scratch);
                previousNormal = normal;
            }
            memPutInt(pointer + 32, transformedNormal);
        }
    }

    @Override
    public void writeBatchVertices(NumericBuffer destinationView, int destinationOffset, int[] source, int vertexCount,
                                   Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                   Matrix4fc textureMatrix, boolean instance, boolean reuseCardinalNormals) {
        if (reuseCardinalNormals) {
            writeCachedNormals(destinationView, destinationOffset, source, vertexCount, pose, scratch,
                colorABGR, packedLight, textureMatrix, instance);
        } else {
            writeBatchVertices(destinationView, destinationOffset, source, vertexCount, pose, scratch,
                colorABGR, packedLight, textureMatrix, instance);
        }
    }

    private static void writeCachedNormals(NumericBuffer destinationView, int destinationOffset, int[] source, int vertexCount,
                                           Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                           Matrix4fc textureMatrix, boolean instance) {
        final ByteBuffer destination = destinationView.buffer();
        if (!destination.isDirect() || vertexCount < 4) {
            SCALAR.writeBatchVertices(destination, destinationOffset, source, vertexCount, pose, scratch,
                colorABGR, packedLight, textureMatrix, instance);
            return;
        }
        final MemorySegment output = destinationView.segment();
        long pointer = memAddress0(destination) + destinationOffset;
        final FloatVector c0 = xyz(pose.m00(), pose.m01(), pose.m02());
        final FloatVector c1 = xyz(pose.m10(), pose.m11(), pose.m12());
        final FloatVector c2 = xyz(pose.m20(), pose.m21(), pose.m22());
        final FloatVector c3 = xyz(pose.m30(), pose.m31(), pose.m32());
        final FloatVector uv0 = textureMatrix == null ? null : uv(textureMatrix.m00(), textureMatrix.m01());
        final FloatVector uv1 = textureMatrix == null ? null : uv(textureMatrix.m10(), textureMatrix.m11());
        final FloatVector uv3 = textureMatrix == null ? null : uv(textureMatrix.m30(), textureMatrix.m31());
        int previousNormal = -1;
        int transformedNormal = 0;
        int cachedNormals = 0;
        int positiveX = 0, negativeX = 0;
        int positiveY = 0, negativeY = 0;
        int positiveZ = 0, negativeZ = 0;
        for (int vertex = 0, out = destinationOffset; vertex < vertexCount; vertex++, out += 36, pointer += 36) {
            final int index = vertex * 8;
            final float x = Float.intBitsToFloat(source[index]);
            final float y = Float.intBitsToFloat(source[index + 1]);
            final float z = Float.intBitsToFloat(source[index + 2]);
            final FloatVector position = Runtime.HAS_Math_fma
                ? c0.fma(FloatVector.broadcast(POSITION, x),
                    c1.fma(FloatVector.broadcast(POSITION, y), c2.fma(FloatVector.broadcast(POSITION, z), c3)))
                : c0.mul(x).add(c1.mul(y).add(c2.mul(z).add(c3)));
            position.intoMemorySegment(output, out, ByteOrder.nativeOrder());
            memPutInt(pointer + 12, PackedVertexMath.multiplyColor(source[index + 5], colorABGR));
            if (textureMatrix == null) {
                memPutInt(pointer + 16, source[index + 3]);
                memPutInt(pointer + 20, source[index + 4]);
            } else {
                final float u = Float.intBitsToFloat(source[index + 3]);
                final float v = Float.intBitsToFloat(source[index + 4]);
                uv0.mul(u).add(uv1.mul(v)).add(uv3)
                    .intoMemorySegment(output, out + 16, ByteOrder.nativeOrder());
            }
            final int light = instance ? packedLight : source[index + 7];
            memPutFloat(pointer + 24, (short) light);
            memPutFloat(pointer + 28, (short) (light >>> 16));
            final int normal = source[index + 6] & 0xFFFFFF;
            if (normal != previousNormal) {
                switch (normal) {
                    case 0x00007F:
                        if ((cachedNormals & 1) == 0) {
                            positiveX = PackedVertexMath.transformNormal(normal, pose, scratch);
                            cachedNormals |= 1;
                        }
                        transformedNormal = positiveX;
                        break;
                    case 0x000081:
                        if ((cachedNormals & 2) == 0) {
                            negativeX = PackedVertexMath.transformNormal(normal, pose, scratch);
                            cachedNormals |= 2;
                        }
                        transformedNormal = negativeX;
                        break;
                    case 0x007F00:
                        if ((cachedNormals & 4) == 0) {
                            positiveY = PackedVertexMath.transformNormal(normal, pose, scratch);
                            cachedNormals |= 4;
                        }
                        transformedNormal = positiveY;
                        break;
                    case 0x008100:
                        if ((cachedNormals & 8) == 0) {
                            negativeY = PackedVertexMath.transformNormal(normal, pose, scratch);
                            cachedNormals |= 8;
                        }
                        transformedNormal = negativeY;
                        break;
                    case 0x7F0000:
                        if ((cachedNormals & 16) == 0) {
                            positiveZ = PackedVertexMath.transformNormal(normal, pose, scratch);
                            cachedNormals |= 16;
                        }
                        transformedNormal = positiveZ;
                        break;
                    case 0x810000:
                        if ((cachedNormals & 32) == 0) {
                            negativeZ = PackedVertexMath.transformNormal(normal, pose, scratch);
                            cachedNormals |= 32;
                        }
                        transformedNormal = negativeZ;
                        break;
                    default:
                        transformedNormal = PackedVertexMath.transformNormal(normal, pose, scratch);
                }
                previousNormal = normal;
            }
            memPutInt(pointer + 32, transformedNormal);
        }
    }

    private static FloatVector xyz(float x, float y, float z) {
        return FloatVector.zero(POSITION).withLane(0, x).withLane(1, y).withLane(2, z);
    }

    private static FloatVector uv(float u, float v) {
        return FloatVector.zero(UV).withLane(0, u).withLane(1, v);
    }
}
