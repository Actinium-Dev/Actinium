package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GeometryPrimitivesTest {
    @Test
    void patchBoundariesDropIncompleteControlPointsAtEachRestart() {
        var indices = ByteBuffer.wrap(new byte[]{2, 3, 4, 5, 8, -1, 7, 6, 5, 4, 3, 2});
        var batch = GeometryPrimitives.indexed(GL40.GL_PATCHES, indices, GL11.GL_UNSIGNED_BYTE,
            indices.remaining(), 8, true, 255, 4);
        assertArrayEquals(new int[]{10, 11, 12, 13, 15, 14, 13, 12}, inputs(batch));
        assertArrayEquals(new int[]{3, 4, 5, 6, 7, 8}, inputs(GeometryPrimitives.arrays(GL40.GL_PATCHES, 3, 8, 6)));
    }

    @Test
    void restartResetsStripParityAndPreservesSharedVertexIds() {
        ByteBuffer data = ByteBuffer.allocate(32).order(ByteOrder.nativeOrder());
        data.position(2);
        for (int i : new int[]{7, 2, 4, 6, 65535, 6, 2, 4}) data.putShort((short) i);
        data.flip().position(2);
        var batch = GeometryPrimitives.indexed(GL11.GL_TRIANGLE_STRIP, data, GL11.GL_UNSIGNED_SHORT, 8, -2, true, 65535);
        assertArrayEquals(new int[]{5, 0, 2, 4}, batch.vertexIds());
        assertArrayEquals(new int[]{5, 0, 2, 2, 0, 4, 4, 0, 2}, inputs(batch));
    }

    @Test
    void adjacencyPicksSharedEdgeVerticesAndUsesLastExplicitNeighbour() {
        var batch = GeometryPrimitives.arrays(GL32.GL_TRIANGLE_STRIP_ADJACENCY, 1, 11);
        assertArrayEquals(new int[]{1, 2, 3, 7, 5, 4, 5, 1, 3, 6, 7, 9, 5, 3, 7, 10, 9, 8}, inputs(batch));
    }

    @Test
    void fanAndLoopCloseEachSegmentIndependently() {
        ByteBuffer indices = ByteBuffer.wrap(new byte[]{3, 7, 3, 5, -1, 1, 0});
        var fan = GeometryPrimitives.indexed(GL11.GL_TRIANGLE_FAN, indices, GL11.GL_UNSIGNED_BYTE, 7, 0, true, 255);
        assertArrayEquals(new int[]{3, 7, 3, 3, 3, 5}, inputs(fan));
        var loop = GeometryPrimitives.indexed(GL11.GL_LINE_LOOP, indices.rewind(), GL11.GL_UNSIGNED_BYTE, 7, 0, true, 255);
        assertArrayEquals(new int[]{3, 7, 7, 3, 3, 5, 5, 3, 1, 0, 0, 1}, inputs(loop));
    }

    @Test
    void denseIndicesKeepEncounterOrderAcrossRestartAndBaseVertexOverflow() {
        var data = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
        data.position(3);
        int[] indices = {1003, 1001, 1002, 1003, -1, 1002, 1001, 1004, 1000};
        for (int index : indices) data.putInt(index);
        data.flip().position(3);
        int base = Integer.MAX_VALUE - 1001;
        var batch = GeometryPrimitives.indexed(GL11.GL_TRIANGLE_STRIP, data, GL11.GL_UNSIGNED_INT,
            indices.length, base, true, -1);
        assertArrayEquals(new int[]{1003 + base, 1001 + base, 1002 + base, 1004 + base, 1000 + base}, batch.vertexIds());
        assertArrayEquals(new int[]{0, 1, 2, 2, 1, 0, 2, 1, 3, 3, 1, 4}, batch.corners());
        assertEquals(3 + indices.length * Integer.BYTES, data.position());
    }

    @Test
    void sparseUnsignedIndicesKeepDistinctVerticesAndRestartBeforeBaseAddition() {
        var data = ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN);
        int[] indices = {Integer.MIN_VALUE, 0, Integer.MAX_VALUE, -1, 0, -2, Integer.MIN_VALUE};
        for (int index : indices) data.putInt(index);
        var batch = GeometryPrimitives.indexed(GL11.GL_TRIANGLES, data.flip(), GL11.GL_UNSIGNED_INT,
            indices.length, 2, true, -1);
        assertArrayEquals(new int[]{Integer.MIN_VALUE + 2, 2, Integer.MIN_VALUE + 1, 0}, batch.vertexIds());
        assertArrayEquals(new int[]{0, 1, 2, 1, 3, 0}, batch.corners());
    }

    @Test
    void restartOnlyDrawAndIncompletePrimitiveKeepTheirVertexSideEffects() {
        var empty = GeometryPrimitives.indexed(GL11.GL_TRIANGLES, ByteBuffer.wrap(new byte[]{-1, -1}),
            GL11.GL_UNSIGNED_BYTE, 2, 17, true, 255);
        assertArrayEquals(new int[0], empty.vertexIds());
        assertArrayEquals(new int[0], empty.corners());
        var incomplete = GeometryPrimitives.indexed(GL11.GL_TRIANGLES, ByteBuffer.wrap(new byte[]{4, 3}),
            GL11.GL_UNSIGNED_BYTE, 2, 17, false, 255);
        assertArrayEquals(new int[]{21, 20}, incomplete.vertexIds());
        assertArrayEquals(new int[0], incomplete.corners());
    }

    @Test
    void denseAndSparsePointDrawsMatchEncounterOrderForAllIndexWidths() {
        var random = new Random(75631);
        for (int type : new int[]{GL11.GL_UNSIGNED_BYTE, GL11.GL_UNSIGNED_SHORT, GL11.GL_UNSIGNED_INT}) {
            int width = type == GL11.GL_UNSIGNED_BYTE ? 1 : type == GL11.GL_UNSIGNED_SHORT ? 2 : 4;
            int sentinel = width == 1 ? 255 : width == 2 ? 65535 : -1;
            for (int trial = 0; trial < 100; trial++) {
                int count = 1 + random.nextInt(200);
                int base = random.nextInt();
                var expected = new LinkedHashMap<Integer, Integer>();
                int[] corners = new int[count];
                int used = 0;
                var data = ByteBuffer.allocate(count * width);
                for (int i = 0; i < count; i++) {
                    int index = i % 7 == 0 ? sentinel : trial % 2 == 0 ? random.nextInt(16) : random.nextInt();
                    if (width == 1) {
                        data.put((byte) index);
                        index &= 255;
                    } else if (width == 2) {
                        data.putShort((short) index);
                        index &= 65535;
                    } else data.putInt(index);
                    if (index != sentinel) corners[used++] = expected.computeIfAbsent(index + base, ignored -> expected.size());
                }
                var batch = GeometryPrimitives.indexed(GL11.GL_POINTS, data.flip(), type, count, base, true, sentinel);
                assertArrayEquals(expected.keySet().stream().mapToInt(Integer::intValue).toArray(), batch.vertexIds());
                assertArrayEquals(Arrays.copyOf(corners, used), batch.corners());
                assertEquals(count * width, data.position());
            }
        }
    }

    private static int[] inputs(GeometryPrimitives.Batch batch) {
        return Arrays.stream(batch.corners()).map(i -> batch.vertexIds()[i]).toArray();
    }
}
