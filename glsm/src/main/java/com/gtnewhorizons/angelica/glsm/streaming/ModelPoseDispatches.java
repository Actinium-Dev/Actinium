package com.gtnewhorizons.angelica.glsm.streaming;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Borrows complete source orders and groups only newly appended nodes for incremental evaluation. */
public final class ModelPoseDispatches {
    private final int maxNodes;
    private int[] starts = new int[0];
    private int[] counts = new int[0];
    private int[] cursors = new int[0];
    private ByteBuffer compactOrder;
    private ByteBuffer selectedOrder;
    private ModelPoseSource selectedSource;
    private int depthCount;
    private int selectedNodes;

    /** Bounds selected order storage by the evaluator's maximum number of matrix records. */
    public ModelPoseDispatches(int maxNodes) { this.maxNodes = maxNodes; }

    /** Selects a full source order for a new forest, or builds an order containing only nodes after firstNode. */
    public void prepare(ModelPoseSource source, int firstNode) {
        final int total = source.nodeCount();
        if (firstNode < 0 || firstNode > total || total > maxNodes) {
            throw new IllegalArgumentException("Model pose node range exceeds the evaluator capacity");
        }
        depthCount = 0;
        selectedNodes = total - firstNode;
        selectedOrder = null;
        selectedSource = null;
        if (selectedNodes == 0) return;
        if (firstNode == 0) {
            selectedOrder = source.depthOrder();
            if (selectedOrder.remaining() != total * Integer.BYTES) {
                throw new IllegalArgumentException("Model pose depth order does not match its node count");
            }
            depthCount = source.depthCount();
            selectedSource = source;
            return;
        }
        ensureDepths(source.depthCount());
        Arrays.fill(counts, 0, source.depthCount(), 0);
        ensureOrder();
        final int[] nodeDepths = source.nodeDepths();
        if (nodeDepths == null) {
            selectFromSourceOrder(source, firstNode);
            return;
        }
        for (int node = firstNode; node < total; node++) {
            final int depth = nodeDepths[node];
            counts[depth]++;
            depthCount = Math.max(depthCount, depth + 1);
        }
        int first = 0;
        for (int depth = 0; depth < depthCount; depth++) {
            starts[depth] = first;
            cursors[depth] = first;
            first += counts[depth];
        }
        final long address = memAddress0(compactOrder);
        for (int node = firstNode; node < total; node++) {
            memPutInt(address + (long) cursors[nodeDepths[node]]++ * Integer.BYTES, node);
        }
    }

    private void ensureOrder() {
        final int bytes = Math.multiplyExact(selectedNodes, Integer.BYTES);
        if (compactOrder == null || compactOrder.capacity() < bytes) {
            final int previous = compactOrder == null ? 0 : compactOrder.capacity() / Integer.BYTES;
            final int capacity = capacity(previous, selectedNodes) * Integer.BYTES;
            compactOrder = compactOrder == null ? memAlloc(capacity) : memRealloc(compactOrder, capacity);
        }
        selectedOrder = compactOrder.position(0).limit(bytes);
    }

    private void selectFromSourceOrder(ModelPoseSource source, int firstNode) {
        final ByteBuffer order = source.depthOrder();
        final int orderBase = order.position();
        final long address = memAddress0(compactOrder);
        final int sourceDepthCount = source.depthCount();
        int next = 0;
        for (int depth = 0; depth < sourceDepthCount; depth++) {
            starts[depth] = next;
            final int first = source.depthFirst(depth);
            final int end = first + source.depthSize(depth);
            for (int index = first; index < end; index++) {
                final int node = order.getInt(orderBase + index * Integer.BYTES);
                if (node < firstNode) continue;
                memPutInt(address + (long) next++ * Integer.BYTES, node);
            }
            counts[depth] = next - starts[depth];
            if (counts[depth] > 0) depthCount = depth + 1;
        }
    }

    /** Returns borrowed full input or owned compact input, valid until the source changes or the next prepare call. */
    public ByteBuffer order() { return selectedOrder; }

    /** Counts selected nodes and therefore the number of uploaded order indices. */
    public int nodeCount() { return selectedNodes; }

    /** Counts depth groups containing the selected nodes. */
    public int depthCount() { return depthCount; }

    /** Returns the first selected order index for a depth group. */
    public int first(int depth) { return selectedSource == null ? starts[depth] : selectedSource.depthFirst(depth); }

    /** Counts selected nodes in a depth group. */
    public int size(int depth) { return selectedSource == null ? counts[depth] : selectedSource.depthSize(depth); }

    /** Reports retained primitive arrays and native compact order storage. */
    public long allocatedBytes() {
        return ((long) starts.length + counts.length + cursors.length) * Integer.BYTES
            + (compactOrder == null ? 0 : compactOrder.capacity());
    }

    /** Releases only owned compact storage; full source buffers remain owned by their source. */
    public void destroy() {
        memFree(compactOrder);
        compactOrder = selectedOrder = null;
        selectedSource = null;
        starts = counts = cursors = new int[0];
        depthCount = selectedNodes = 0;
    }

    private void ensureDepths(int required) {
        if (required <= counts.length) return;
        final int capacity = capacity(counts.length, required);
        starts = Arrays.copyOf(starts, capacity);
        counts = Arrays.copyOf(counts, capacity);
        cursors = Arrays.copyOf(cursors, capacity);
    }

    private int capacity(int previous, int required) {
        if (required > maxNodes) throw new IllegalArgumentException("Model pose hierarchy exceeds the evaluator capacity");
        return (int) Math.min(maxNodes, Math.max(required, previous == 0 ? 16L : previous * 2L));
    }
}
