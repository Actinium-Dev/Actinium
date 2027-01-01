package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Mesh;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationShaderCompiler;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;

/** Expands consecutive patches without splitting a shared edge or duplicating TES invocations. */
final class TessellationBatch implements AutoCloseable {
    static final int LEVEL_BYTES = 6 * Float.BYTES;
    private static final int VERTEX_BYTES = 4 * Float.BYTES;
    private static final int HEADER_BYTES = 3 * VERTEX_BYTES;
    private final int storageRange;
    private ByteBuffer coordinates;
    private ByteBuffer indices;
    private int vertexCount;
    private int indexCount;
    private int generated;

    TessellationBatch(int storageRange) {
        this.storageRange = storageRange;
    }

    ByteBuffer coordinates() { return coordinates; }
    ByteBuffer indices() { return indices; }
    int vertices() { return vertexCount; }
    int corners() { return indexCount; }
    int generated() { return generated; }

    int fill(ContextState state, TessellationDomain domain, @Nullable ByteBuffer levels, int first, int count,
             int perInstance, int firstPatch, int recordStride, long geometryBytes, boolean rotateProvoking) {
        coordinates = reserve(coordinates, HEADER_BYTES);
        coordinates.clear().position(HEADER_BYTES);
        if (indices != null) indices.clear();
        vertexCount = indexCount = generated = 0;
        int arity = domain.primitiveVertices();
        Mesh mesh = null;
        int patch = first;
        for (; patch < count; patch++) {
            int offset = patch * LEVEL_BYTES;
            if (mesh == null || levels != null && !sameLevels(levels, offset)) {
                mesh = levels == null
                    ? domain.generate(state.patchOuter[0], state.patchOuter[1], state.patchOuter[2], state.patchOuter[3],
                        state.patchInner[0], state.patchInner[1])
                    : domain.generate(levels.getFloat(offset), levels.getFloat(offset + 4), levels.getFloat(offset + 8),
                        levels.getFloat(offset + 12), levels.getFloat(offset + 16), levels.getFloat(offset + 20));
                generated++;
            }
            if (mesh.indices().length == 0) continue;
            int vertices = vertexCount + mesh.coordinates().length / 3;
            int corners = indexCount + mesh.indices().length;
            // One patch may require several GS draws. Its TES vertices must still be evaluated once.
            if ((long) vertices * recordStride > storageRange || (long) vertices * VERTEX_BYTES + HEADER_BYTES > storageRange
                || (long) corners * Integer.BYTES > storageRange
                || indexCount != 0 && corners / arity * geometryBytes > storageRange) {
                if (indexCount == 0) throw new IllegalArgumentException("A tessellated patch exceeds the storage buffer range");
                break;
            }
            coordinates = reserve(coordinates, HEADER_BYTES + vertices * VERTEX_BYTES);
            indices = reserve(indices, corners * Integer.BYTES);
            float[] xyz = mesh.coordinates();
            for (int i = 0; i < xyz.length; i += 3) {
                coordinates.putFloat(xyz[i]).putFloat(xyz[i + 1]).putFloat(xyz[i + 2]).putInt(patch);
            }
            int[] elements = mesh.indices();
            if (rotateProvoking && arity > 1) {
                for (int i = 0; i < elements.length; i += arity) {
                    indices.putInt(vertexCount + elements[i + arity - 1]);
                    for (int j = 0; j < arity - 1; j++) indices.putInt(vertexCount + elements[i + j]);
                }
            } else {
                for (int element : elements) indices.putInt(vertexCount + element);
            }
            vertexCount = vertices;
            indexCount = corners;
        }
        if (indexCount != 0) {
            int groups = Math.ceilDiv(vertexCount, TessellationShaderCompiler.LOCAL_SIZE);
            coordinates.flip().putInt(vertexCount).putInt(state.patchVertices).putInt(perInstance)
                .putInt(Math.min(groups, InvocationDispatch.MAX_GROUPS_PER_DISPATCH));
            for (float value : state.patchOuter) coordinates.putFloat(value);
            for (float value : state.patchInner) coordinates.putFloat(value);
            coordinates.putInt(firstPatch).putInt(0).rewind();
            indices.flip();
        }
        return patch;
    }

    private static boolean sameLevels(ByteBuffer levels, int offset) {
        for (int i = 0; i < LEVEL_BYTES; i += Long.BYTES) {
            if (levels.getLong(offset + i) != levels.getLong(offset + i - LEVEL_BYTES)) return false;
        }
        return true;
    }

    private ByteBuffer reserve(ByteBuffer buffer, int bytes) {
        if (buffer == null) return MemoryUtilities.memAlloc(bytes);
        if (bytes <= buffer.capacity()) return buffer;
        return MemoryUtilities.memRealloc(buffer, Math.min(storageRange, Math.max(bytes, buffer.capacity() + buffer.capacity() / 2)));
    }

    @Override
    public void close() {
        if (coordinates != null) MemoryUtilities.memFree(coordinates);
        if (indices != null) MemoryUtilities.memFree(indices);
    }
}
