package com.gtnewhorizons.angelica.glsm.streaming;

import java.nio.ByteBuffer;

/**
 * Supplies one immutable version of a model forest for depth-ordered GPU evaluation.
 * Returned buffers and arrays are borrowed read-only until the source version changes or the source is deleted.
 * Callers must obtain them again after a version change, including append updates within a stable generation.
 */
public interface ModelPoseSource {
    /** Changes after any root, node, or depth-order input is modified. */
    long version();

    /**
     * Changes when existing roots or nodes are modified or discarded. A stable generation permits only
     * appended records, with every parent preceding its child in node storage. Existing root and node
     * records must remain unchanged throughout that generation.
     */
    default long generation() { return version(); }

    /** Returns column-major root matrices in {@link GpuModelPoseLayout#ROOT_STRIDE} records. */
    ByteBuffer roots();

    /** Returns local node records in {@link GpuModelPoseLayout#NODE_STRIDE} records. */
    ByteBuffer nodes();

    /** Returns unsigned node indices grouped by increasing tree depth. */
    ByteBuffer depthOrder();

    /**
     * Returns existing node depths indexed by node, or null when the source does not retain them.
     * The borrowed array covers {@link #nodeCount()} entries and avoids rebuilding the full order for append updates.
     * Sources exposing depths must order node indices increasingly within each depth group.
     */
    default int[] nodeDepths() { return null; }

    /** Counts complete root records in {@link #roots()}. */
    int rootCount();

    /** Counts nodes and output matrices. */
    int nodeCount();

    /** Counts depth groups, with all parents appearing in earlier groups. */
    int depthCount();

    /** Returns a depth group's first index in {@link #depthOrder()}, measured in indices. */
    int depthFirst(int depth);

    /** Returns the number of node indices in a depth group. */
    int depthSize(int depth);
}
