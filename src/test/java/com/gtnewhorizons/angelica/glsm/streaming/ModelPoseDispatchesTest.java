package com.gtnewhorizons.angelica.glsm.streaming;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ModelPoseDispatchesTest {
    @Test
    void borrowedDepthsGroupAppendedNodesWithoutRequestingTheFullSourceOrder() {
        final DepthSource source = new DepthSource();
        final ModelPoseDispatches dispatches = new ModelPoseDispatches(512);
        try {
            source.append(-1, 0, -1);
            dispatches.prepare(source, 0);
            assertSame(source.depthOrder(), dispatches.order());
            assertMatchesParentDepths(source, dispatches, 0);
            source.append(0, 3, -1, 2);
            source.rejectOrderQueries = true;
            dispatches.prepare(source, 3);
            assertMatchesParentDepths(source, dispatches, 3);
            source.append(4);
            dispatches.prepare(source, 7);
            assertMatchesParentDepths(source, dispatches, 7);
            dispatches.prepare(source, source.nodeCount());
            assertEquals(0, dispatches.nodeCount());
            assertEquals(0, dispatches.depthCount());
            assertNull(dispatches.order());
        } finally {
            dispatches.destroy();
        }
    }

    @Test
    void borrowedAndGenericSourcesMatchIndependentParentTraversalAcrossGrowthAndReplacement() {
        for (Source source : new Source[] {new Source(), new DepthSource()}) {
            final ModelPoseDispatches dispatches = new ModelPoseDispatches(512);
            try {
                final Random random = new Random(0x4445505448L);
                for (int generation = 0; generation < 3; generation++) {
                    source.clear();
                    for (int batch = 0; batch < 5; batch++) {
                        final int firstNode = source.nodeCount();
                        for (int added = 0; added < (1 << (batch + 4)); added++) {
                            final int count = source.nodeCount();
                            source.append(count == 0 || count % 71 == 0 ? -1 : count % 3 == 0 ? random.nextInt(count) : count - 1);
                        }
                        dispatches.prepare(source, firstNode);
                        assertMatchesParentDepths(source, dispatches, firstNode);
                    }
                }
            } finally {
                dispatches.destroy();
            }
        }
    }

    @Test
    void genericAppendPreservesTheOrderWithinEachSourceDepthGroup() {
        final Source source = new Source();
        final ModelPoseDispatches dispatches = new ModelPoseDispatches(512);
        try {
            source.append(-1, 0, -1);
            dispatches.prepare(source, 0);
            source.append(0, 3, -1, 2);
            source.reverseGroups = true;
            final ByteBuffer order = source.depthOrder();
            final int[] expected = new int[source.nodeCount() - 3];
            int selected = 0;
            for (int index = 0; index < source.nodeCount(); index++) {
                final int node = order.getInt(order.position() + index * Integer.BYTES);
                if (node >= 3) expected[selected++] = node;
            }
            dispatches.prepare(source, 3);
            assertEquals(selected, dispatches.nodeCount());
            for (int index = 0; index < selected; index++) {
                assertEquals(expected[index], dispatches.order().getInt(index * Integer.BYTES));
            }
            for (int depth = 0; depth < dispatches.depthCount(); depth++) {
                final int start = dispatches.first(depth);
                for (int index = 0; index < dispatches.size(depth); index++) {
                    assertEquals(depth, source.depths[dispatches.order().getInt((start + index) * Integer.BYTES)]);
                }
            }
        } finally {
            dispatches.destroy();
        }
    }

    @Test
    void rejectsNodeRangesOutsideTheSourceAndEvaluatorCapacity() {
        final Source source = new Source();
        final ModelPoseDispatches dispatches = new ModelPoseDispatches(2);
        try {
            source.append(-1, 0);
            assertThrows(IllegalArgumentException.class, () -> dispatches.prepare(source, -1));
            assertThrows(IllegalArgumentException.class, () -> dispatches.prepare(source, 3));
            source.append(1);
            assertThrows(IllegalArgumentException.class, () -> dispatches.prepare(source, 0));
        } finally {
            dispatches.destroy();
        }
    }

    private static void assertMatchesParentDepths(Source source, ModelPoseDispatches dispatches, int firstNode) {
        assertEquals(source.nodeCount() - firstNode, dispatches.nodeCount());
        final ByteBuffer order = dispatches.order();
        assertEquals(dispatches.nodeCount() * Integer.BYTES, order.remaining());
        final int[] expectedDepths = new int[source.nodeCount()];
        int depthCount = 0;
        for (int node = firstNode; node < source.nodeCount(); node++) {
            for (int parent = source.parents[node]; parent >= 0; parent = source.parents[parent]) expectedDepths[node]++;
            depthCount = Math.max(depthCount, expectedDepths[node] + 1);
        }
        assertEquals(depthCount, dispatches.depthCount());
        int selected = 0;
        for (int depth = 0; depth < depthCount; depth++) {
            assertEquals(selected, dispatches.first(depth));
            int count = 0;
            for (int node = firstNode; node < source.nodeCount(); node++) {
                if (expectedDepths[node] != depth) continue;
                assertEquals(node, order.getInt(order.position() + selected++ * Integer.BYTES));
                count++;
            }
            assertEquals(count, dispatches.size(depth));
        }
        assertEquals(dispatches.nodeCount(), selected);
    }

    private static class Source implements ModelPoseSource {
        private final ByteBuffer order = BufferUtils.createByteBuffer(515 * Integer.BYTES);
        final int[] parents = new int[512];
        final int[] depths = new int[512];
        private final int[] sizes = new int[512];
        private final int[] starts = new int[512];
        private int nodeCount;
        private int depthCount;
        private long version;
        private long generation;
        boolean rejectOrderQueries;
        boolean reverseGroups;

        void clear() {
            nodeCount = depthCount = 0;
            rejectOrderQueries = false;
            Arrays.fill(sizes, 0);
            generation++;
            version++;
        }

        void append(int... appendedParents) {
            for (int parent : appendedParents) {
                final int node = nodeCount++;
                parents[node] = parent;
                depths[node] = parent < 0 ? 0 : depths[parent] + 1;
                sizes[depths[node]]++;
                depthCount = Math.max(depthCount, depths[node] + 1);
            }
            version++;
        }

        @Override public long version() { return version; }
        @Override public long generation() { return generation; }
        @Override public int rootCount() { return 1; }
        @Override public int nodeCount() { return nodeCount; }
        @Override public int depthCount() { return depthCount; }
        @Override public ByteBuffer roots() { throw new AssertionError("Root matrices are not needed to group node indices"); }
        @Override public ByteBuffer nodes() { throw new AssertionError("Node records are not needed to group node indices"); }
        @Override public ByteBuffer depthOrder() {
            rejectQuery();
            order.clear();
            int next = 0;
            for (int depth = 0; depth < depthCount; depth++) {
                starts[depth] = next;
                for (int index = 0; index < nodeCount; index++) {
                    final int node = reverseGroups ? nodeCount - index - 1 : index;
                    if (depths[node] == depth) order.putInt((3 + next++) * Integer.BYTES, node);
                }
            }
            return order.position(3 * Integer.BYTES).limit((3 + nodeCount) * Integer.BYTES);
        }
        @Override public int depthFirst(int depth) { rejectQuery(); return starts[depth]; }
        @Override public int depthSize(int depth) { rejectQuery(); return sizes[depth]; }
        private void rejectQuery() {
            if (rejectOrderQueries) throw new AssertionError("Borrowed depths must avoid rebuilding the full source order");
        }
    }

    private static final class DepthSource extends Source {
        @Override public int[] nodeDepths() { return depths; }
    }
}
