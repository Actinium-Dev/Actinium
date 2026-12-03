package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;

/** Holds captured model vertices and separate scratch for software transformations. */
public final class TemplateBuffer {
    private static final int ATLAS_UV_COMPATIBLE = 1;
    private static final int REUSE_CARDINAL_NORMALS = 2;

    public final int[] data;
    private int[] work;
    public final int vertexCount;
    public final int drawMode;
    /** Computed once from immutable source UVs before a draw may select an atlas texture. */
    public final boolean atlasUvCompatible;
    /** Selects the cached writer only when a standard axis normal recurs after another normal. */
    public final boolean reuseCardinalNormals;
    long bucketEpoch;
    int bucketIndex;
    private SoftwareVertexTransforms softwareOwner;
    private int softwareSource;
    private long softwareSourceGeneration;
    private boolean softwareRetired;

    public TemplateBuffer(int[] data, int vertexCount, int drawMode) {
        this.data = data;
        this.vertexCount = vertexCount;
        this.drawMode = drawMode;
        final int attributes = sourceAttributes(data, vertexCount);
        atlasUvCompatible = (attributes & ATLAS_UV_COMPATIBLE) != 0;
        reuseCardinalNormals = (attributes & REUSE_CARDINAL_NORMALS) != 0;
    }

    private static int sourceAttributes(int[] data, int vertexCount) {
        if (vertexCount == 0) return 0;
        int attributes = ATLAS_UV_COMPATIBLE;
        int seenNormals = 0;
        int previousNormal = -1;
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            final int offset = vertex * VERTEX_SIZE;
            if ((attributes & ATLAS_UV_COMPATIBLE) != 0) {
                final float u = Float.intBitsToFloat(data[offset + TEX_X_INDEX]);
                final float v = Float.intBitsToFloat(data[offset + TEX_Y_INDEX]);
                if (!(u >= 0 && u <= 1 && v >= 0 && v <= 1)) attributes &= ~ATLAS_UV_COMPATIBLE;
            }
            if ((attributes & REUSE_CARDINAL_NORMALS) == 0) {
                final int normal = data[offset + NORMAL_INDEX] & 0xFFFFFF;
                if (normal != previousNormal) {
                    final int axis = switch (normal) {
                        case 0x00007F -> 1;
                        case 0x000081 -> 2;
                        case 0x007F00 -> 4;
                        case 0x008100 -> 8;
                        case 0x7F0000 -> 16;
                        case 0x810000 -> 32;
                        default -> 0;
                    };
                    if ((seenNormals & axis) != 0) attributes |= REUSE_CARDINAL_NORMALS;
                    seenNormals |= axis;
                    previousNormal = normal;
                }
            }
            if (attributes == REUSE_CARDINAL_NORMALS) break;
        }
        return attributes;
    }

    /** Counts allocated source and software scratch arrays without creating the scratch. */
    public long allocatedBytes() {
        return ((long) data.length + (work == null ? 0 : work.length)) * Integer.BYTES;
    }

    /** Allocates mutable attribute scratch only when a generic CPU writer needs it. */
    int[] work() {
        if (work == null) work = data.clone();
        return work;
    }

    /** Registers immutable software input once for the current backend provider. */
    public int softwareSource(SoftwareVertexTransforms transforms) {
        if (softwareRetired) return 0;
        if (softwareOwner != transforms) {
            softwareOwner = transforms;
            softwareSourceGeneration = transforms.sourceAllocationGeneration();
            softwareSource = transforms.register(this, data, vertexCount);
        } else if (softwareSource == 0) {
            final long generation = transforms.sourceAllocationGeneration();
            if (softwareSourceGeneration != generation) {
                softwareSourceGeneration = generation;
                softwareSource = transforms.register(this, data, vertexCount);
            }
        }
        return softwareSource;
    }

    /** Releases the cached source after the last queued use of this template. */
    void retireSoftwareSource() {
        if (softwareOwner != null) softwareOwner.invalidate(this);
        softwareOwner = null;
        softwareSource = 0;
        softwareRetired = true;
    }
}
