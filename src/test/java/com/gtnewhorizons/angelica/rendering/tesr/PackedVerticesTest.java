package com.gtnewhorizons.angelica.rendering.tesr;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackedVerticesTest {
    @Test
    void itemVerticesMatchTheFormatWalkerWhenReusingALightmappedBuffer() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        buffer.pos(1, 2, 3).color(40, 50, 60, 70).tex(0.5, 0.75).lightmap(128, 240).endVertex();
        buffer.pos(4, 5, 6).color(10, 20, 30, 40).tex(0.0, 0.25).lightmap(160, 224).endVertex();
        final int[] previous = borrow(vertices, buffer);
        vertices.reset();
        buffer.finishDrawing();

        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        buffer.pos(-1.25, 2, 3).color(23, 45, 67, 89).tex(0.5, 0.25).normal(0, -1, 0).endVertex();
        buffer.pos(4, 5.75, -6).color(255, 254, 253, 252).tex(0.125, 1).normal(1, 0, -1).endVertex();
        final int[] expected = new int[previous.length];
        SharedVertexLayout.pack(buffer.getByteBuffer(), new VertexFormat(DefaultVertexFormats.ITEM),
            buffer.getVertexCount(), expected);
        assertSame(previous, borrow(vertices, buffer));
        assertArrayEquals(expected, previous);
    }

    @Test
    void itemSourceStopsBeingAvailableOnceTheSharedArrayCanContainChanges() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        buffer.pos(1, 2, 3).color(23, 45, 67, 89).tex(0.5, 0.25).normal(0, -1, 0).endVertex();
        final ByteBuffer source = buffer.getByteBuffer();
        final VertexFormat format = buffer.getVertexFormat();
        final int count = buffer.getVertexCount();

        assertSame(source, vertices.originalItemVertices(source, format, count));
        final int[] modified = borrow(vertices, buffer);
        modified[5] = 0x12345678;
        assertNull(vertices.originalItemVertices(source, format, count));
        assertEquals(0x12345678, borrow(vertices, buffer)[5]);

        vertices.reset();
        assertSame(source, vertices.originalItemVertices(source, format, count));
        final int[] owned = own(vertices, buffer);
        owned[5] = 0x12345678;
        assertNull(vertices.originalItemVertices(source, format, count));
        assertEquals(0x12345678, borrow(vertices, buffer)[5]);
        assertNull(vertices.originalItemVertices(source, new VertexFormat(format), count));
    }

    @Test
    void consecutiveEqualSizedDrawsReuseCapacityAndReplaceTheirContents() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder first = positions(1, 2);
        final int[] borrowed = borrow(vertices, first);
        vertices.reset();
        final BufferBuilder second = positions(10, 20);

        assertSame(borrowed, borrow(vertices, second));
        assertEquals(Float.floatToRawIntBits(10), borrowed[0]);
        assertEquals(Float.floatToRawIntBits(20), borrowed[SharedVertexLayout.VERTEX_INTS]);
    }

    @Test
    void smallerDrawsKeepCapacityAndClearOnlyMissingSlotsInTheirValidPrefix() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final int[] borrowed = borrow(vertices, positions(1, 2, 3));
        Arrays.fill(borrowed, -1);
        final int[] previous = borrowed.clone();
        vertices.reset();

        final BufferBuilder texturedNormal = new BufferBuilder(256);
        texturedNormal.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);
        texturedNormal.pos(5, 6, 7).tex(0.25, 0.75).normal(0, 1, 0).endVertex();

        assertSame(borrowed, borrow(vertices, texturedNormal));
        assertEquals(Float.floatToRawIntBits(0.25F), borrowed[3]);
        assertEquals(Float.floatToRawIntBits(0.75F), borrowed[4]);
        assertEquals(0, borrowed[5]);
        assertEquals(127 << 8, borrowed[6]);
        assertEquals(0, borrowed[7]);
        assertArrayEquals(Arrays.copyOfRange(previous, 8, previous.length),
            Arrays.copyOfRange(borrowed, 8, borrowed.length));

        vertices.reset();
        assertSame(borrowed, borrow(vertices, positions(8, 9)));
        for (int vertex = 0; vertex < 2; vertex++) {
            for (int slot = 3; slot < SharedVertexLayout.VERTEX_INTS; slot++) {
                assertEquals(0, borrowed[vertex * SharedVertexLayout.VERTEX_INTS + slot]);
            }
        }
    }

    @Test
    void growthPreservesTheNextDrawWithoutRetainingThePreviousSnapshot() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final int[] small = borrow(vertices, positions(1));
        vertices.reset();
        final BufferBuilder larger = positions(2, 3, 4);
        final int[] grown = borrow(vertices, larger);
        assertNotSame(small, grown);
        assertTrue(grown.length >= larger.getVertexCount() * SharedVertexLayout.VERTEX_INTS);

        vertices.reset();
        assertSame(grown, borrow(vertices, positions(5, 6)));
        assertEquals(Float.floatToRawIntBits(6), grown[SharedVertexLayout.VERTEX_INTS]);
    }

    @Test
    void ownedFirstKeepsCallerChangesVisibleToImmediateDraws() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder buffer = positions(1);
        final int[] owned = own(vertices, buffer);
        owned[5] = 0x12345678;
        buffer.getByteBuffer().putFloat(0, 42);

        assertSame(owned, borrow(vertices, buffer));
        assertEquals(0x12345678, borrow(vertices, buffer)[5]);
        assertEquals(Float.floatToRawIntBits(1), owned[0]);
    }

    @Test
    void ownedAfterBorrowCopiesTheCurrentFilledContentsWithoutRepacking() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder buffer = positions(1, 2);
        final int[] borrowed = borrow(vertices, buffer);
        borrowed[5] = 0x12345678;
        borrowed[6] = 127 << 8;
        borrowed[7] = 240 | 192 << 16;
        buffer.getByteBuffer().putFloat(0, 42);

        final int[] owned = own(vertices, buffer);

        assertNotSame(borrowed, owned);
        assertArrayEquals(borrowed, owned);
        assertSame(owned, own(vertices, buffer));
        owned[5] = 0x23456789;
        assertSame(owned, borrow(vertices, buffer));
        assertEquals(0x23456789, borrow(vertices, buffer)[5]);
    }

    @Test
    void laterDrawsLeaveOwnedSnapshotsAndTemplateStorageUnchanged() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder first = positions(1, 2);
        final int[] borrowed = borrow(vertices, first);
        final int[] owned = own(vertices, first);
        final TemplateBuffer template = new TemplateBuffer(owned, first.getVertexCount(), first.getDrawMode());
        final int[] expected = owned.clone();
        vertices.reset();

        assertSame(borrowed, borrow(vertices, positions(10, 20)));
        assertArrayEquals(expected, owned);
        assertArrayEquals(expected, template.data);
        assertArrayEquals(expected, template.work());

        vertices.reset();
        final int[] nextOwned = own(vertices, positions(30, 40));
        assertNotSame(owned, nextOwned);
        assertArrayEquals(expected, owned);
    }

    @Test
    void replayRecordingCopiesBorrowedVerticesBeforeTheNextDrawReusesThem() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final int[] borrowed = borrow(vertices, positions(1, 2));
        final EntityRenderCommands.Stream recorded = new EntityRenderCommands.Stream();
        recorded.capture(borrowed, 2);
        final int[] expected = borrowed.clone();

        vertices.reset();
        assertSame(borrowed, borrow(vertices, positions(10, 20)));

        assertNotSame(borrowed, recorded.vertices);
        assertArrayEquals(expected, recorded.vertices);
        assertEquals(2, recorded.vertexCount);
    }

    @Test
    void itemTemplateCaptureOwnsItsVerticesAcrossBorrowedDraws() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        buffer.pos(1, 2, 3).color(10, 20, 30, 40).tex(0.25, 0.75).normal(0, 1, 0).endVertex();
        final int[] borrowed = borrow(vertices, buffer);
        final TemplateBuffer template = TemplateCapture.fromItemBuffer(buffer, 240 | 192 << 16);
        final int[] expected = template.data.clone();

        vertices.reset();
        borrow(vertices, positions(10));
        Arrays.fill(borrowed, -1);

        assertNotSame(borrowed, template.data);
        assertArrayEquals(expected, template.data);
        assertArrayEquals(expected, template.work());
        assertEquals(240 | 192 << 16, template.data[7]);
    }

    @Test
    void failedPackingDoesNotCachePartialDataAndRetainsReusableCapacity() {
        final SharedVertexLayout.PackedVertices vertices = new SharedVertexLayout.PackedVertices();
        final BufferBuilder first = positions(1, 2);
        final int[] borrowed = borrow(vertices, first);
        vertices.reset();
        final BufferBuilder incomplete = positions(10, 20);
        final ByteBuffer source = incomplete.getByteBuffer();
        source.limit(Float.BYTES);
        assertThrows(IndexOutOfBoundsException.class, () -> borrow(vertices, incomplete));
        source.limit(source.capacity());

        assertSame(borrowed, borrow(vertices, incomplete));
        assertEquals(Float.floatToRawIntBits(10), borrowed[0]);
        assertEquals(Float.floatToRawIntBits(20), borrowed[SharedVertexLayout.VERTEX_INTS]);
    }

    private static BufferBuilder positions(float... xCoordinates) {
        final BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
        for (float x : xCoordinates) buffer.pos(x, 0, 0).endVertex();
        return buffer;
    }

    private static int[] borrow(SharedVertexLayout.PackedVertices vertices, BufferBuilder buffer) {
        return vertices.borrowed(buffer.getByteBuffer(), buffer.getVertexFormat(), buffer.getVertexCount());
    }

    private static int[] own(SharedVertexLayout.PackedVertices vertices, BufferBuilder buffer) {
        return vertices.owned(buffer.getByteBuffer(), buffer.getVertexFormat(), buffer.getVertexCount());
    }
}
