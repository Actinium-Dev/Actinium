package com.gtnewhorizons.angelica.glsm.recording.commands;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/**
 * Groups a display list's {@link IndexedDrawCapture}s by {@link AttribLayoutKey} and
 * builds one shared (VBO, EBO) pair per group at the end of compilation, filling each
 * capture's placeholder command with its draw parameters. The vertex array is created
 * lazily by {@link IndexedDrawBatch#bind()} in the context that replays the list.
 */
public final class IndexedDrawBatchBuilder {

    private final ObjectArrayList<IndexedDrawCapture> captures = new ObjectArrayList<>();

    public boolean isEmpty() {
        return captures.isEmpty();
    }

    public void add(IndexedDrawCapture capture) {
        captures.add(capture);
    }

    public List<IndexedDrawCapture> getCaptures() {
        return captures;
    }

    private static GroupResult buildGroup(ObjectArrayList<IndexedDrawCapture> group) {
        long totalVertexBytes = 0;
        long totalIndexBytes = 0;
        final var groupSize = group.size();
        final Object[] groupArray = group.elements();
        for (int cIndex = 0; cIndex < groupSize; cIndex++) {
            IndexedDrawCapture c = (IndexedDrawCapture) groupArray[cIndex];
            totalVertexBytes += (long) c.vertexCount * c.layoutKey.stride();
            totalIndexBytes += (long) c.indexCount * 4;   // always GL_UNSIGNED_INT
        }
        if (totalVertexBytes > Integer.MAX_VALUE || totalIndexBytes > Integer.MAX_VALUE) {
            throw new IllegalStateException("batch exceeds 2GiB — split needed");
        }

        int sharedVBO = 0;
        int sharedEBO = 0;
        ByteBuffer eboData = null;
        boolean success = false;

        final int n = group.size();
        final int[] drawModes = new int[n];
        final int[] indexCounts = new int[n];
        final long[] indexOffsets = new long[n];

        try {
            sharedVBO = GLSMBuffers.glGenBuffers();
            sharedEBO = GLSMBuffers.glGenBuffers();
            eboData = MemoryUtilities.memAlloc((int) totalIndexBytes);

            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, sharedVBO);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, totalVertexBytes, GL15.GL_STATIC_DRAW);

            int vboBytePos = 0;
            int eboBytePos = 0;
            int vertexBase = 0;
            final long eboAddr = memAddress0(eboData);

            for (int g = 0; g < n; g++) {
                final IndexedDrawCapture c = (IndexedDrawCapture) groupArray[g];
                final int vBytes = c.vertexCount * c.layoutKey.stride();
                GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, vboBytePos, c.vertexData);

                final long srcIdxAddr = memAddress0(c.indexData);
                final int idxBytes = c.indexCount * 4;
                if (vertexBase == 0) {
                    // First capture (or a group that starts at 0) — indices are already
                    // rebased to [0..vertexCount) in IndexedDrawCapture, so a raw bulk copy
                    // is correct and strictly faster than the per-index loop.
                    memCopy(srcIdxAddr, eboAddr + eboBytePos, idxBytes);
                } else {
                    final long dstBase = eboAddr + eboBytePos;
                    for (int i = 0; i < c.indexCount; i++) {
                        memPutInt(dstBase + i * 4L, memGetInt(srcIdxAddr + i * 4L) + vertexBase);
                    }
                }

                drawModes[g] = c.drawMode;
                indexCounts[g] = c.indexCount;
                indexOffsets[g] = eboBytePos;

                vboBytePos += vBytes;
                eboBytePos += idxBytes;
                vertexBase += c.vertexCount;
            }

            eboData.position(0).limit((int) totalIndexBytes);

            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedEBO);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, eboData, GL15.GL_STATIC_DRAW);

            success = true;
            return new GroupResult(new IndexedDrawBatch(group.get(0).layoutKey, sharedVBO, sharedEBO),
                group, drawModes, indexCounts, indexOffsets);
        } finally {
            if (eboData != null) MemoryUtilities.memFree(eboData);
            if (!success) {
                if (sharedVBO != 0) GLSMBuffers.glDeleteBuffers(sharedVBO);
                if (sharedEBO != 0) GLSMBuffers.glDeleteBuffers(sharedEBO);
            }
        }
    }

    public List<IndexedDrawBatch> build() {
        final ObjectArrayList<IndexedDrawBatch> out = new ObjectArrayList<>();
        if (captures.isEmpty()) return out;

        final int prevVBO = GLStateManager.getBoundVBO();
        final int prevEBO = GLStateManager.getBoundEBO();

        final ObjectArrayList<GroupResult> results = new ObjectArrayList<>();
        boolean success = false;
        try {
            final Object2ObjectLinkedOpenHashMap<AttribLayoutKey, ObjectArrayList<IndexedDrawCapture>> groups = new Object2ObjectLinkedOpenHashMap<>();
            final var capturesSize = captures.size();
            final Object[] capturesArray = captures.elements();
            for (int cIndex = 0; cIndex < capturesSize; cIndex++) {
                IndexedDrawCapture c = (IndexedDrawCapture) capturesArray[cIndex];
                groups.computeIfAbsent(c.layoutKey, k -> new ObjectArrayList<>()).add(c);
            }

            for (ObjectArrayList<IndexedDrawCapture> group : groups.values()) {
                results.add(buildGroup(group));
            }
            // Placeholder fill is deferred until every group's GL work has succeeded.
            final var resultsSize = results.size();
            final Object[] resultsArray = results.elements();
            for (int rIndex = 0; rIndex < resultsSize; rIndex++) {
                GroupResult r = (GroupResult) resultsArray[rIndex];
                r.commit();
            }
            final var results2Size = results.size();
            final Object[] results2Array = results.elements();
            for (int rIndex = 0; rIndex < results2Size; rIndex++) {
                GroupResult r = (GroupResult) results2Array[rIndex];
                out.add(r.batch);

            }
            success = true;
        } finally {
            if (!success) {
                final var results3Size = results.size();
                final Object[] results3Array = results.elements();
                for (int rIndex = 0; rIndex < results3Size; rIndex++) {
                    GroupResult r = (GroupResult) results3Array[rIndex];
                    r.batch.delete();
                }
            }
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevEBO);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVBO);
        }

        return out;
    }

    private record GroupResult(IndexedDrawBatch batch, ObjectArrayList<IndexedDrawCapture> captures,
                               int[] drawModes, int[] indexCounts, long[] indexOffsets) {
        void commit() {
            final var size = captures.size();
            final Object[] array = captures.elements();
            for (int i = 0; i < size; i++) {
                ((IndexedDrawCapture) array[i]).placeholder.fill(batch, drawModes[i], indexCounts[i], GL11.GL_UNSIGNED_INT, indexOffsets[i]);
            }
        }
    }
}
