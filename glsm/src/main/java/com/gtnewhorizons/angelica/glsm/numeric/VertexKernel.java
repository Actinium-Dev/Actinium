package com.gtnewhorizons.angelica.glsm.numeric;

import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.nio.ByteBuffer;

/** Transforms packed model vertices directly into the existing 36-byte batch layout. */
public interface VertexKernel {
    /** Writes vertexCount vertices without changing either buffer's position or the source array. */
    void writeBatchVertices(ByteBuffer destination, int destinationOffset, int[] source, int vertexCount,
                            Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                            Matrix4fc textureMatrix, boolean instance);

    /** Writes through the buffer owner's cached view without creating a view for this operation. */
    default void writeBatchVertices(NumericBuffer destination, int destinationOffset, int[] source, int vertexCount,
                                    Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                    Matrix4fc textureMatrix, boolean instance) {
        writeBatchVertices(destination.buffer(), destinationOffset, source, vertexCount, pose, scratch,
            colorABGR, packedLight, textureMatrix, instance);
    }

    /** Uses immutable-source metadata to select normal reuse without scanning the source during a write. */
    default void writeBatchVertices(NumericBuffer destination, int destinationOffset, int[] source, int vertexCount,
                                    Matrix4fc pose, Vector3f scratch, int colorABGR, int packedLight,
                                    Matrix4fc textureMatrix, boolean instance, boolean reuseCardinalNormals) {
        writeBatchVertices(destination, destinationOffset, source, vertexCount, pose, scratch,
            colorABGR, packedLight, textureMatrix, instance);
    }
}
