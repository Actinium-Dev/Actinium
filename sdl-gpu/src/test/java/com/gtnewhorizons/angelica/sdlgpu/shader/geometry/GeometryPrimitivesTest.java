package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class GeometryPrimitivesTest {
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

    private static int[] inputs(GeometryPrimitives.Batch batch) {
        return Arrays.stream(batch.corners()).map(i -> batch.vertexIds()[i]).toArray();
    }
}
